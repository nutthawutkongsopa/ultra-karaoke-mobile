# Ultra Karaoke สำหรับ Android

[Ultra Karaoke](https://github.com/nutthawutkongsopa/ultra-karaoke) สำหรับโทรทัศน์ Android (Android TV, Google TV) โทรศัพท์ และแท็บเล็ต ใช้งานด้วยรีโมตของโทรทัศน์หรือสัมผัสหน้าจอ

- เล่นไฟล์ EMK, NCN, KAR, MP3 และวิดีโอ ปรับคีย์ เทมโป และเสียงร้องได้
- ค้นหาและเล่นคาราโอเกะจาก YouTube แบบสตรีม ไม่เก็บไฟล์ไว้ในเครื่อง
- ซินธ์มิกเซอร์ โปรไฟล์ เอฟเฟกต์ เมดเลย์ และจังหวะ
- ส่งภาพไปมือถือ แท็บเล็ต หรือทีวีเครื่องอื่นผ่านเครือข่ายหรือ Wi-Fi ที่เครื่องนี้ปล่อยเอง เปิดดูด้วยเบราว์เซอร์ (เมนู › จอ 2)
- เล่นเพลงต่อเมื่อกดปุ่มโฮม สลับแอป หรือปิดหน้าจอโทรศัพท์ พัก ข้ามเพลง หรือหยุดได้จากการแจ้งเตือน
- วิดีโอและภาพบนจอ 2 เล่นต่อในหน้าต่างเล็กเมื่อกดปุ่มโฮม (เครื่องที่รองรับ Picture-in-Picture)
- ควบคุมจากโทรศัพท์ด้วย [Ultra Karaoke Remote](https://github.com/nutthawutkongsopa/ultra-karaoke-remote)

รองรับ Android 8 ขึ้นไป ทั้งแบบ 32 และ 64 บิต

สิ่งที่ต่างจากรุ่นคอมพิวเตอร์: ไม่รองรับปลั๊กอิน VST หน้าต่างที่สอง คีย์บอร์ด MIDI และการเก็บคลิปจาก YouTube ไว้ในคลัง ส่วนการแก้ชื่อเพลงลงในไฟล์ใช้ได้กับ MP3, M4A, MP4, OGG และ FLAC

## เริ่มใช้งาน

1. เปิดแอปและอนุญาตให้เข้าถึงไฟล์
2. คัดลอกเพลงไปไว้ในโฟลเดอร์ `Karaoke` ของเครื่อง และวางซาวด์ฟ้อนท์ (.sf2) ใน `Karaoke/SoundFont` เพลง EMK, NCN และ KAR คัดลอกไปทั้งไฟล์ `.zip` ได้เลย ไม่ต้องแตกไฟล์ หากเก็บเพลงไว้ในไดรฟ์ USB ให้เพิ่มโฟลเดอร์ที่ ตั้งค่า › คลังเพลง โทรศัพท์บางรุ่นต้องเปิด OTG ในการตั้งค่าของเครื่องก่อน และบางรุ่นต้องอนุญาตให้แอปเข้าถึงไฟล์ทั้งหมด
3. กด สแกนเพลง ที่ ตั้งค่า › คลังเพลง และเลือกซาวด์ฟ้อนท์ที่ ตั้งค่า › ซาวด์ฟ้อนท์

| ปุ่มบนรีโมต | หน้าที่ |
|---|---|
| OK | ค้นหาเพลง |
| ขึ้น / ลง | คิวเพลง |
| ย้อนกลับ | เมนู |

ในมิกเซอร์และหน้าตั้งค่า ให้เลื่อนไปที่แถบเลื่อน กด OK ใช้ปุ่มลูกศรปรับค่า แล้วกด OK อีกครั้งเมื่อเสร็จ

บนโทรศัพท์ ให้แตะหน้าจอเพื่อเปิดเมนู

หากเมนูและหน้าต่างใหญ่เกินไป ให้กด − ที่ช่อง ขนาด ในเมนู (60-100%) ขนาดเนื้อร้องปรับแยกที่ ตั้งค่า › เนื้อร้อง

## Build

ต้องมี JDK 17, Android SDK 36, NDK 28.2, Rust, [cargo-ndk](https://github.com/bbqsrc/cargo-ndk), git และ make

```sh
rustup target add armv7-linux-androideabi aarch64-linux-android
git clone --recurse-submodules https://github.com/nutthawutkongsopa/ultra-karaoke-mobile
cd ultra-karaoke-mobile
./gradlew assembleRelease
```

ได้ไฟล์ที่ `app/build/outputs/apk/release/app-release.apk` สำหรับ emulator ให้ใช้ `rustup target add x86_64-linux-android` และ `./gradlew assembleDebug -Pabis=x86_64`

ตัวโปรแกรมอยู่ใน submodule `player` ซึ่งคือ repo ของรุ่นคอมพิวเตอร์ ส่วนที่มีเฉพาะ Android อยู่ใน `player/src/android.rs` และ `player/src/app/android.rs`

## License

GPL-3.0-or-later เพราะรวม [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) และ libmpv ไว้ใน APK ส่วนโค้ดใน `player` ใช้สัญญาอนุญาต MIT
