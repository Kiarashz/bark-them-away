# Meow Out

An Android app that uses an overhead phone camera to detect cats, track an [**Apitor Robot J**](https://www.apitor.com/) via an ArUco marker, and drive the robot (manually or automatically) while playing a repellent sound.

## Demo

The video is a complementary walkthrough of the app in action. Follow the setup guide below to get your own system running.

![Meow Out demo](docs/media/demo.gif)

[Watch the full-quality video (MP4)](docs/media/demo.mp4)

## Technology Stack

| Area | Technology |
|---|---|
| Language / UI | Kotlin 2.2, Jetpack Compose (Material 3), MVVM/MVI-style ViewModel |
| Camera | CameraX 1.4 (Camera2 interop for lens intrinsics, ultra-wide 0.5x) |
| Robot tracking | OpenCV 4.10 ArUco markers (`DICT_4X4_50`, fallback `DICT_6X6_250`) with pose smoothing |
| Floor calibration | Homography / metric floor plane solved from the robot's ArUco marker (0.5 m grid, safe drive boundary) |
| Cat detection | Custom overhead fine-tuned **YOLO11n** (FP16 `.tflite`) running offline on Google **LiteRT** (~5 Hz) |
| Robot control | Bluetooth Low Energy (GATT) to [Apitor Robot J](https://www.apitor.com/), closed-loop PID navigation with optical watchdog |
| Audio | Android repellent sound player |
| Async | Kotlin Coroutines |
| Build | Gradle (Kotlin DSL), AGP 9.5, minSdk 24 |

### How it works

```mermaid
flowchart LR
  Cam[CameraX frames] --> Aruco[OpenCV ArUco robot tracking ~30 FPS]
  Cam --> Yolo[YOLO11n on LiteRT cat detection ~5 Hz]
  Aruco --> Calib[Floor homography]
  Yolo --> Calib
  Calib --> SM[System state machine]
  SM --> Nav[PID navigation]
  SM --> Snd[Repellent sound]
  Nav --> BLE[BLE to Robot J]
```

## Getting Started: User Guide

> [!TIP]
> **Easier calibration and control:** the phone is usually mounted overhead, so tapping its screen is awkward. Enable **Developer options** and **USB debugging** on the Android device, connect it to your computer, and run the app from **Android Studio**. Use Android Studio's **Running Devices** window to mirror the phone's real screen, so you can calibrate (`Auto-Calibrate`, `B0..B3` handles, `Confirm`) and drive the app with your mouse.

### 1. ArUco Marker Requirements

- **Dictionary**: **4x4 ArUco Dictionary (`DICT_4X4_50`)** is the primary default dictionary supported by the system (with `DICT_6X6_250` fallback).
- **Marker Size**: Measure the outer black-square side length of your printed ArUco marker once with a ruler (in centimeters, e.g., `10.0 cm`).
- **Placement**:
  - **On the Robot**: Print one ArUco marker (e.g., `DICT_4X4_50` tag ID `0`) and mount it **flat on top of the robot**.
  - **Orientation**: Align the top edge of the marker (from corner 0 to corner 1) with the **forward travel direction** of the robot.
  - **On the Floor**: You do **not** need to draw, tape, or measure any physical rectangle on the floor. Auto-calibration uses the robot's ArUco marker directly.

---

### 2. Step-by-Step ArUco Automatic Floor Calibration

#### Step 1: Physical Setup
1. **Mount the Camera Overhead**: Position your Android phone in a stationary overhead fixture or stand overlooking the room floor with an unobstructed view.
2. **Mount the ArUco Marker on the Robot**: Attach your flat printed 4x4 ArUco marker on top of the Apitor Robot J, with its top edge facing forward.
3. **Place the Robot on the Floor**: Set the robot anywhere clearly visible on the flat floor inside the camera view. *(Calibrating with the marker mounted on the robot aligns the exact tracking plane of the robot; a flat marker placed directly on the floor also works.)*

---

#### Step 2: Open Application & Verify Tracking
1. Launch the application on your Android device and grant camera permissions.
2. Verify that the live camera feed is displaying (at ultra-wide `0.5x` zoom when supported).
3. Confirm the vision pipeline detects the robot marker and renders a **green bounding box**, **tag ID label**, **yellow centroid dot**, and **red directional heading arrow**.

---

#### Step 3: Run One-Tap ArUco Auto-Calibration
1. Tap **`Recalibrate Floor`** in the Telemetry HUD panel to open the full-screen calibration view (any active robot navigation halts immediately).
2. Confirm or enter your printed marker's physical side length in **`Marker (cm)`** (default `10.0 cm`, accepted range `2.0–100.0 cm`).
3. Keep the robot/marker stationary and tap **`Auto-Calibrate`**.
4. Within a couple of seconds, the app captures a steady burst of frames, solves the floor plane and metric scale while the phone stays stationary, and overlays a **green `0.5 m` perspective metric grid** across the floor.

---

#### Step 4: Optional Multi-Spot Refinement (Wide Rooms / Steep Angles)
For large rooms or steep overhead camera angles:
1. Move the robot (or marker) to a second well-separated floor location and tap **`Add Sample (1/3)`**.
2. Optionally move to a third distinct location and tap **`Add Sample (2/3)`**.
3. The `0.5 m` metric grid and quality badge (`HIGH` / `MEDIUM`) update automatically across all captured spots (`1/3`, `2/3`, `3/3`).

---

#### Step 5: Adjust Safe Drive Boundary & Confirm
1. Drag the four cyan handles **`B0..B3`** if you want to fence off walls, cabinets, or furniture.
   - This **Safe Drive Boundary** can be any convex shape—it only restricts where the robot is allowed to drive and **never distorts metric floor scale or distances**.
2. Tap **`Confirm`** to save the calibration, exit full-screen mode, and begin operating.
3. Calibration (metric floor transform, marker size, and safe drive boundary) is saved automatically and persists across app restarts.

> [!NOTE]
> The 4 safe drive boundary handles **`B0..B3`** must form a **strictly convex quadrilateral** (no crossed/bowtie edges). If invalid, the border turns red until corrected.

---

#### Step 6: On-Demand Recalibration or Reset
If the overhead camera mount is bumped or relocated:
- Tap **`Recalibrate Floor`** at any time (active navigation halts automatically).
- Tap **`Auto-Calibrate`** to re-solve the floor plane, adjust **`B0..B3`** if needed, and tap **`Confirm`**.
- Tap **`Reset`** inside calibration mode to clear captured samples and restore default inset boundary handles.

---

### 3. Overhead Cat Detection & Operating Modes

- **Custom Offline On-Device Detector**: Cat detection runs 100% offline using the bundled overhead-fine-tuned YOLO11n FP16 model (`cat_detector_yolo11n_fp16.tflite`) on Google LiteRT at a `0.45` default confidence threshold (~5 Hz, running off the 30 FPS robot ArUco tracking critical path).
- **Robot Self-Exclusion**: Detections overlapping the robot's `1.5x`-expanded ArUco marker footprint are automatically ignored so the robot never targets itself.
- **Manual Mode (Default)**: When a cat is detected, the app highlights the cat on the camera overlay and plays a `100%`-volume random repellent sound (continuing for 15 seconds after the cat leaves view), while the robot only drives where you manually tap inside the safe drive boundary.
- **Auto Mode**: When a cat is detected inside the safe drive boundary, the app plays the `100%`-volume repellent sound and automatically drives the robot toward the cat's floor position.
