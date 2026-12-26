//! `rfd`'s file dialogs for Android, under the same names, so the player's calls stay as they are.
//! They are drawn by `MainActivity`, and so is the text box behind [`ask_text`].

#![cfg(target_os = "android")]

use android_activity::{AndroidApp, InputStatus};
use jni::JavaVM;
use jni::objects::{JObject, JString, JValue};
use std::path::{Path, PathBuf};
use std::sync::OnceLock;
use std::thread::ThreadId;
use std::time::Duration;

static APP: OnceLock<AndroidApp> = OnceLock::new();
static MAIN: OnceLock<ThreadId> = OnceLock::new();

/// Give the app to call Java through; from `android_main`, before anything else here.
pub fn set_app(app: AndroidApp) {
    let _ = MAIN.set(std::thread::current().id());
    let _ = APP.set(app);
}

/// Wait for a dialog of `MainActivity` on the player's own thread. Keys and touches still reach that
/// thread meanwhile, and Android kills an app that leaves them unread for five seconds.
fn dialog(method: &str, args: &[&str]) -> Option<String> {
    if MAIN.get() != Some(&std::thread::current().id()) {
        return activity(method, args);
    }
    std::thread::scope(|s| {
        let job = s.spawn(|| activity(method, args));
        while !job.is_finished() {
            if let Ok(mut events) = APP.get()?.input_events_iter() {
                while events.next(|_| InputStatus::Handled) {}
            }
            std::thread::sleep(Duration::from_millis(20));
        }
        job.join().ok().flatten()
    })
}

/// Call `String MainActivity.<method>(String...)` and wait; `None` = null (cancelled) or it threw.
pub fn activity(method: &str, args: &[&str]) -> Option<String> {
    // SAFETY: the VM is set by android-activity before `android_main`, the activity is the app's own.
    let vm = unsafe { JavaVM::from_raw(ndk_context::android_context().vm().cast()) }.ok()?;
    let activity = unsafe { JObject::from_raw(APP.get()?.activity_as_ptr().cast()) };
    let mut env = vm.attach_current_thread().ok()?;
    let res = env.with_local_frame(16 + args.len() as i32, |env| -> jni::errors::Result<Option<String>> {
        let strings = args.iter().map(|a| env.new_string(a)).collect::<Result<Vec<_>, _>>()?;
        let values: Vec<JValue> = strings.iter().map(|s| JValue::Object(s)).collect();
        let sig = format!("({})Ljava/lang/String;", "Ljava/lang/String;".repeat(args.len()));
        let out = JString::from(env.call_method(&activity, method, sig, &values)?.l()?);
        Ok(if out.is_null() { None } else { Some(env.get_string(&out)?.into()) })
    });
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_describe();
        let _ = env.exception_clear();
    }
    res.ok().flatten()
}

/// Android's own text box, for the on-screen keyboard and voice input. `None` = cancelled.
/// Not from the player's own thread, which has a song to draw and keys to read meanwhile.
pub fn ask_text(title: &str, text: &str) -> Option<String> {
    activity("askText", &[title, text])
}

#[derive(Default)]
pub struct FileDialog {
    title: String,
    exts: Vec<String>,
    dir: String,
    name: String,
}

impl FileDialog {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn add_filter(mut self, _name: impl Into<String>, exts: &[impl ToString]) -> Self {
        self.exts.extend(exts.iter().map(|e| e.to_string().to_lowercase()));
        self
    }

    pub fn set_directory(mut self, dir: impl AsRef<Path>) -> Self {
        self.dir = dir.as_ref().to_string_lossy().into_owned();
        self
    }

    pub fn set_file_name(mut self, name: impl Into<String>) -> Self {
        self.name = name.into();
        self
    }

    pub fn set_title(mut self, title: impl Into<String>) -> Self {
        self.title = title.into();
        self
    }

    /// `what`: file, files, folder or save.
    fn run(self, what: &str) -> Option<Vec<PathBuf>> {
        let paths = dialog("pickPath", &[what, &self.title, &self.exts.join(","), &self.dir, &self.name])?;
        Some(paths.lines().map(PathBuf::from).collect())
    }

    pub fn pick_file(self) -> Option<PathBuf> {
        self.run("file")?.pop()
    }

    pub fn pick_files(self) -> Option<Vec<PathBuf>> {
        self.run("files")
    }

    pub fn pick_folder(self) -> Option<PathBuf> {
        self.run("folder")?.pop()
    }

    pub fn save_file(self) -> Option<PathBuf> {
        self.run("save")?.pop()
    }
}

/// Android's `JavaVM`, for libraries that call Java themselves.
pub fn java_vm() -> *mut std::ffi::c_void {
    ndk_context::android_context().vm()
}
