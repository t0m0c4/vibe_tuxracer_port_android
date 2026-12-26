<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.webp" alt="Extreme Tux Racer Android Icon" width="110" />
</p>

<h1 align="center">Extreme Tux Racer — Android Gyro Port</h1>

<p align="center">
  An Android port of the open-source Linux downhill racing game <a href="https://github.com/lutris/extremetuxracer"><b>Extreme Tux Racer</b></a>, built with Kotlin, OpenGL ES 2.0, Jetpack Compose, and <b>Android Gyroscope steering</b>.
</p>

## Screenshots

| Live 3D Gameplay (Bunny Hill) | Home Menu |
| :---: | :---: |
| ![Live 3D Gameplay on Bunny Hill](screenshots/03_gameplay_bunny_hill.png) | ![Home Menu](screenshots/01_home_menu.png) |

| 22 Classic Courses & Lighting Options | Gyro Steering & Settings |
| :---: | :---: |
| ![Course Selection](screenshots/02_course_select.png) | ![Gyro Steering and Settings](screenshots/04_gyro_settings.png) |

## Features

- **Android Gyroscope Steering**: Turn or tilt your phone left and right to steer Tux down the mountain (`Sensor.TYPE_GAME_ROTATION_VECTOR` with automatic fallback to `TYPE_ROTATION_VECTOR`, raw `TYPE_GYROSCOPE`, or `TYPE_ACCELEROMETER`).
  - **Gyro Steering Wheel** mode (default) — hold in landscape and turn like a steering wheel.
  - **Gyro Yaw Turn** mode — turn the phone horizontally left/right.
  - **Touch Buttons** fallback mode — on-screen steering buttons for emulators or tabletop play.
  - Live HUD gyro steering indicator, one-tap **ZERO** recenter button, plus adjustable sensitivity, deadzone, and invert settings.
- **Faithful Extreme Tux Racer Physics & Engine**:
  - Ported Bogacki-Shampine **ODE23** adaptive physics solver (`PhysicsEngine.kt`): gravity, snow/ice/rock friction & spring-damper forces, roll normal carving, paddling, braking, jump charging, aerodynamic drag, tree collision deflection, and herring collection.
  - Exact heightmap barycentric elevation/normal/surface-type interpolation and course mirroring.
  - Articulated 3D sphere-skeleton character animation & polyhedron collision (`Tux`, `Trixi`, `Boris`, `Samuel`, `Beastie`).
- **22 Classic Courses & 2 Cups**:
  - All 22 default Extreme Tux Racer courses (from *Bunny Hill* to *Path of Daggers*) with original elevation maps, terrain textures, skyboxes (Sunny, Cloudy, Evening, Night), trees, herring, and flags.
  - **Canadian Cup** and **Swiss Cup** event modes plus persisted personal best times, herring counts, and scores.
- **OpenGL ES 2.0 Renderer & Authentic Audio**:
  - 6-sided skyboxes, smooth multi-terrain alpha-blended meshes, directional lighting, shiny ice specular highlights, distance fog, snow spray particles, falling 3D snow, snow track marks, and character ground shadow.
  - Original WAV terrain/pickup/crash SFX (`SoundPool`) and OGG music tracks (`MediaPlayer`).

## Controls

| Action | Control |
| --- | --- |
| **Steer Left / Right** | Turn / tilt phone (Gyro) or `◀` / `▶` in Touch mode |
| **Recenter Gyro** | Tap **ZERO** in top-center HUD |
| **Paddle (Accelerate)** | Hold **PADDLE** (bottom-right) |
| **Jump** | Hold **JUMP** to charge, release to leap (bottom-right) |
| **Brake / Tight Carve** | Hold **BRAKE** (bottom-left) |
| **Air Tricks** | Hold **TRICK** while airborne + steer/paddle/brake |
| **Camera View** | Tap **CAM** (`Follow` / `Behind` / `Above`) |

## Building & Running

1. Open the project in **Android Studio**.
2. Connect an Android device (API 26+) or select an Android Emulator.
3. Click **Run (`▶`)** or build via Gradle:
   ```bash
   ./gradlew :app:assembleDebug :app:testDebugUnitTest
   ```

## License & Attribution

Game assets, icon artwork, and original engine design are derived from **Extreme Tux Racer** (licensed under **GNU General Public License v2** — see `app/src/main/assets/etr/COPYING`).
