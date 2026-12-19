# ASCII Wall

Android-приложение: берёт видео, превращает в ASCII-анимацию, дальше два пути:

- **Живые обои** — клип крутится на рабочем столе по кругу (только пока экран включён).
- **MP4** — рендер с кодированием H.264 в `Movies/ASCII Wall`, опционально со звуком оригинала.

## Как собрать APK через GitHub

1. Создай пустой репозиторий, залей содержимое этой папки (вместе с `.github`).
2. Открой вкладку **Actions** → workflow **Build APK** (запустится сам после push, либо **Run workflow**).
3. По окончании скачай артефакт `AsciiWall-debug-apk`, внутри `app-debug.apk`.

Gradle wrapper не нужен: workflow сам ставит Gradle 8.11.1 и JDK 17.

## Как пользоваться

1. «Выбрать видео» — приложение сканирует кадры (одно видео → один раз).
2. Стиль (символы, цвет, контраст, свечение) меняется мгновенно, без пересканирования.
3. Детализация, fps, длительность и формат кадра требуют «Пересканировать».
4. «Поставить на обои» — откроется системный выбор живых обоев. После смены стиля или видео нажми кнопку ещё раз.
5. «Сохранить MP4» — файл появится в галерее.

## Устройство

- `ClipBuilder` — видео → кадры сетки (яркость + RGB на ячейку), сохраняет в `AsciiClip`.
- `AsciiRenderer` — единый рендер сетки на любой `Canvas` (превью, обои, кодер) + bloom через цепочку уменьшенных буферов.
- `Mp4Exporter` — `MediaCodec` (Surface) + `MediaMuxer`, AAC копируется без перекодирования.
- `AsciiWallpaperService` — `WallpaperService`, рисует в буфер 720 px по короткой стороне, чтобы не жрать батарею.
- UI — Jetpack Compose + Material 3.

## Ограничения

- Звук копируется только если он AAC (почти всегда так для видео с телефона).
- Экспорт идёт, пока приложение на экране; при сворачивании система может его прибить.
- minSdk 29 (Android 10).

## Credits and adapted ideas

- The wallpaper engine lifecycle and background rendering approach were informed by
  [uvazhaemiygit/ascii-live-wallpaper](https://github.com/uvazhaemiygit/ascii-live-wallpaper).
- The 20-look preset collection is an Android-native adaptation inspired by
  [xand0dev/ascii-render](https://github.com/xand0dev/ascii-render) (MIT).
  Presets are mapped to the controls supported by this renderer; browser-only
  export and editing features are not included.
