# Stack Surge (Android)

A crisp, lightweight, one-tap 2.5D isometric arcade stacking game built natively for Android (API 24–35, zero third-party dependencies).

## Gameplay Highlights
- **One-Tap Precision**: Tap anywhere the instant the sliding slab aligns with your tower. Overhangs slice off and tumble away with gravity.
- **Perfect Streak & Comeback Expand**: Chain **5 Perfect hits** in a row to trigger **Fever (+1 bonus points)** and **expand your slab back wider** for clutch recoveries.
- **Two Modes**:
  - **Classic** — Smoothly escalating speed for deep flow state.
  - **Turbo 2×** — Fast start, double points, pure adrenaline.
- **Procedural Audio & Tactile Haptics**: Real-time synthesized pentatonic marimba chimes that ascend in pitch as your combo grows, paired with crisp vibration feedback (both toggleable in-game).
- **Full-Tower Showcase**: Zooms out smoothly on Game Over so you can admire your colorful monument from base to peak.

## Install on Android
Download the latest signed APK from the **Releases** section of this repository, tap the downloaded `.apk` file on your Android phone, and allow installing from your browser/files app if prompted.

## Build From Source
Requires JDK 11+ and Android SDK (`build-tools;35.0.0`, `platforms;android-35`):

```bash
chmod +x build_apk.sh
./build_apk.sh
```

The signed APK is output to `dist/StackSurge-v1.0.0.apk`.
