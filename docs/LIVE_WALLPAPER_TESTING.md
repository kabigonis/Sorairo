# Live wallpaper testing

This build includes animated previews in Sorairo and the Android live-wallpaper service for imported GIF and video files.

## Device test checklist

1. Install the debug APK on an Android device.
2. Import a small GIF and select it as the current wallpaper in Sorairo. Confirm that the in-app preview animates.
3. Use the system apply action and choose Sorairo in Android's live-wallpaper picker.
4. Confirm the animation appears on the Android home screen. If the device offers a lock-screen placement option, test that separately.
5. Repeat with an MP4 video and confirm playback loops.
6. Switch to another Sorairo theme with wallpaper-follow enabled. Confirm that the system wallpaper changes too.
7. Turn home & lock sync off and confirm automatic theme changes only update the home-screen target.
8. Reboot or leave and return to the home screen; confirm the live wallpaper resumes.

## Notes

- Android's own wallpaper picker controls initial live-wallpaper confirmation and placement. Sorairo cannot silently override the system's choice.
- Test GIF and video files from local storage first; online theme wallpaper downloads are currently static-image sources.
- Record device model, Android version, media format, and any relevant logcat errors for failures.

## Tablet checklist (live tab)

- [ ] Short, long (1000+ frames) and large GIFs: smooth, launcher stays responsive, speed matches a browser.
- [ ] A GIF set to loop a fixed number of times stops on its last frame.
- [ ] H.264 MP4, vertical, HEVC, WebM, MKV, with audio, with rotation metadata: plays, loops, silent, fills the screen, upright, not stretched.
- [ ] Poweramp keeps playing while setting, previewing and showing a video wallpaper.
- [ ] With Sorairo already the live wallpaper, switch video to video, video to GIF, **GIF to video**.
- [ ] Screen off, another app in front, battery saver: playback stops, then resumes.
- [ ] Reboot: the wallpaper comes back.
- [ ] Unsupported or damaged file: a dialog gives the reason, nothing is added or changed.
- [ ] Rotate the tablet with a GIF and with a video.
- [ ] Import 150 MB and 300 MB videos; note time and `adb logcat -s SorairoLive`. A 1 GB file must be refused cleanly.
- [ ] Export a backup with large videos and restore it.

To measure above the limits, raise `MAX_VIDEO_BYTES` / `MAX_GIF_BYTES` in `LiveMedia.kt` in a test build.
