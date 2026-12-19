# ASCII Wall

Android-приложение: берёт видео, превращает в ASCII-анимацию, дальше два пути:

- **Живые обои** — клип крутится на рабочем столе по кругу (только пока экран включён).
- **MP4** — рендер с кодированием H.264 в `Movies/ASCII Wall`, опционально со звуком оригинала.

## Как собрать APK через GitHub

1. Открой вкладку **Actions** → workflow **Build APK**.
2. По окончании скачай артефакт `AsciiWall-debug-apk`, внутри `app-debug.apk`.

Workflow ставит JDK, Gradle, Android NDK и Rust targets, затем собирает Rust JNI-библиотеки для ARM64, ARMv7 и x86_64 вместе с APK.

## Архитектура

- `native/` — Rust core, JNI ABI и горячие циклы обработки пикселей.
- `RustCore.kt` — JNI bridge с идентичным Kotlin fallback.
- `ClipBuilder` — Android MediaMetadataRetriever пока декодирует/масштабирует кадры; Rust упаковывает пиксели в формат ASCII-клипа.
- `AsciiRenderer` — пока Kotlin/Android Canvas; следующий этап миграции — вычисление глифов, палитры и эффектов в Rust.
- `Mp4Exporter` — Android MediaCodec/MediaMuxer; H.264 аппаратно кодирует Android.
- `AsciiWallpaperService` и Compose UI — Android lifecycle/UI.

## Сборка

Если `cargo-ndk` доступен в PATH, Gradle собирает Rust-библиотеки автоматически. Если его нет, приложение собирается с Kotlin fallback без Rust-ускорения. Для полного native build нужны Rust targets `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android` и Android NDK.

## Ограничения

- Звук копируется только если он AAC.
- Экспорт идёт, пока приложение на экране; при сворачивании система может его прибить.
- minSdk 29 (Android 10).

## Credits and adapted ideas

- The wallpaper engine lifecycle and background rendering approach were informed by
  [uvazhaemiygit/ascii-live-wallpaper](https://github.com/uvazhaemiygit/ascii-live-wallpaper).
- The 20-look preset collection is an Android-native adaptation inspired by
  [xand0dev/ascii-render](https://github.com/xand0dev/ascii-render) (MIT).
