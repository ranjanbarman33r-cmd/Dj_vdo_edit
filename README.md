# Dj Video Editor

Android video editor built with Kotlin, Jetpack Compose (Material 3) and AndroidX Media3.

## Getting the APK (no Android Studio needed)

1. Push to any branch — GitHub Actions builds a **debug APK** automatically.
2. Open the repo's **Actions** tab → latest *Android Build* run → **Artifacts** → `DjVideoEditor-debug-apk`.
3. Push a tag like `v0.1.0` to also publish a **GitHub Release** with the APK attached:
   `git tag v0.1.0 && git push origin v0.1.0`

## Architecture (MVVM + Repository)

```
app/src/main/java/com/djvdoedit/
├── data/      MediaStore video repository, JSON project storage
├── domain/    Timeline model (Clip, Timeline, Project) + pure edit operations
├── render/    ExoPlayer preview, thumbnail loader + LruCache, Media3 Transformer export (WorkManager)
└── ui/        Compose screens: home, picker, editor (timeline + preview), export, navigation
```

## Performance design

- Preview: one ExoPlayer + TextureView per active layer (max 5 pooled), driven by a shared virtual clock; layer drags update the preview live.
- Timeline composes only the thumbnail tiles near the viewport (windowed, lazy) — long videos cost the same as short ones.
- Thumbnails are decoded on a background dispatcher, served from an `LruCache`, and pre-fetched when clips are added.
- Scrubbing uses keyframe seeks while the finger is down and one exact seek on release.
- Export runs in `WorkManager` with Media3 Transformer (hardware MediaCodec) at full quality.

## Roadmap

- [x] Phase 1 — project scaffold, CI, timeline + preview, trim / split / delete, multi-clip merge, basic export
- [x] Phase 1.1 — export aspect ratio (auto / 16:9 / 9:16 / 1:1), foreground export notification, per-clip speed (0.25x–4x), export progress restore
- [x] Phase 1.2 — layer-based editor (one video = one layer, drag to move/trim/reorder with live preview), canvas shapes
- [ ] Phase 2 — transitions: crossfade / slide transitions
- [ ] Phase 3 — text overlays, stickers, colour filters / LUT
- [ ] Phase 4 — audio tracks, volume mixing, fades, mute original
