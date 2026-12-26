//! `midir` with no ports: the real one links libamidi, which the library cannot load without on Android 8 and 9.
// shortcut: no MIDI keyboards or hardware synths; use the real crate once Android 10 is the oldest supported

use std::fmt;

#[derive(Debug)]
pub struct Error;

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter) -> fmt::Result {
        f.write_str("no MIDI on Android")
    }
}

pub struct Port;
pub struct MidiInput;
pub struct MidiOutput;
pub struct MidiInputConnection<T>(T);
pub struct MidiOutputConnection(());

impl MidiInput {
    pub fn new(_name: &str) -> Result<Self, Error> {
        Ok(Self)
    }

    pub fn ports(&self) -> Vec<Port> {
        Vec::new()
    }

    pub fn port_name(&self, _port: &Port) -> Result<String, Error> {
        Err(Error)
    }

    pub fn connect<T>(self, _port: &Port, _name: &str, _f: impl FnMut(u64, &[u8], &mut T) + Send + 'static, _data: T) -> Result<MidiInputConnection<T>, Error> {
        Err(Error)
    }
}

impl MidiOutput {
    pub fn new(_name: &str) -> Result<Self, Error> {
        Ok(Self)
    }

    pub fn ports(&self) -> Vec<Port> {
        Vec::new()
    }

    pub fn port_name(&self, _port: &Port) -> Result<String, Error> {
        Err(Error)
    }

    pub fn connect(self, _port: &Port, _name: &str) -> Result<MidiOutputConnection, Error> {
        Err(Error)
    }
}

impl MidiOutputConnection {
    pub fn send(&mut self, _msg: &[u8]) -> Result<(), Error> {
        Err(Error)
    }
}
