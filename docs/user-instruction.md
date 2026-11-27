# User Instruction & Calibration Guide: Vision-Guided Robotics Controller

## 1. ArUco Marker Requirements

- **Dictionary**: **4x4 ArUco Dictionary (`DICT_4X4_50`)** is the primary default dictionary supported by the system (with `DICT_6X6_250` fallback).
- **Placement**:
  - **On the Robot**: Print one ArUco marker (e.g., `DICT_4X4_50` tag ID `0`) and mount it **flat on top of the robot**.
  - **Orientation**: Align the top edge of the marker (from corner 0 to corner 1) with the **forward travel direction** of the robot.
  - **On the Floor**: Do **not** place ArUco markers on the ground. Ground calibration uses 4 corner points defining the navigable floor area.

---

## 2. Step-by-Step Floor Calibration Procedure

### Step 1: Physical Setup
1. **Prepare the Floor Zone**: Measure or mark out a rectangular area on your floor (by default 2.0 m wide × 1.5 m high, or any 4-corner planar floor region).
2. **Mount the Camera Overhead**: Position your Android phone in an overhead fixture or stand overlooking the floor area with an unobstructed top-down view.
3. **Mount the ArUco Marker on the Robot**: Attach your printed 4x4 ArUco marker flat on top of the Apitor Robot J, with its top edge facing forward.

---

### Step 2: Open Application & Verify Tracking
1. Launch the application on your Android device and grant camera permissions.
2. Verify that the live camera feed is displaying (at ultra-wide 0.5x zoom).
3. Place your robot inside the camera frame. The vision pipeline will detect the marker and render a **green bounding box**, **tag ID label**, **yellow centroid dot**, and **red directional heading arrow**.

---

### Step 3: Trigger Floor Recalibration Mode
1. In the Telemetry HUD panel at the bottom of the screen, tap the **`Recalibrate Floor`** button (cyan text).
2. The live camera overlay unlocks 4 draggable cyan handles:
   - **P0 (0, 0)**: Top-Left corner of your floor rectangle
   - **P1 (W, 0)**: Top-Right corner
   - **P2 (W, H)**: Bottom-Right corner
   - **P3 (0, H)**: Bottom-Left corner
3. A cyan grid fill and dashed boundary lines will appear over the camera view.

---

### Step 4: Adjust the 4 Corner Handles
1. Touch and drag handle **P0** to align with the **Top-Left** corner of your physical floor space.
2. Drag **P1** to the **Top-Right** corner.
3. Drag **P2** to the **Bottom-Right** corner.
4. Drag **P3** to the **Bottom-Left** corner.

> [!NOTE]  
> The 4 handles must form a **strictly convex quad** (no self-intersecting or collapsed edges). If the quad becomes invalid or non-convex, the handles and border will turn red as a warning.

---

### Step 5: Confirm & Save Calibration
1. Once all 4 handles match your floor corners, tap **`Confirm Quad`** in the HUD toolbar.
2. The system computes the 3×3 perspective transformation matrix (H) and locks the handles.
3. Observe the ground pose telemetry as you move the robot:
   - **`Pos: (x.xx m, y.yy m)`**: Ground coordinates in real-world metric space.
   - **`θ: xx°`**: Ground-plane heading angle.
4. Calibration is saved automatically to device storage (`SharedPreferences`) and persists across app restarts.

---

### Step 6: On-Demand Recalibration
If the overhead camera mount is bumped or shifted during operation:
- Tap **`Recalibrate Floor`** from the toolbar at any time.
- If navigation is active, the system safely pauses the robot before unlocking calibration handles.
- Re-adjust the handles to your 4 floor corners and tap **`Confirm Quad`**.

---

## 3. Overhead Cat Detection & Operating Modes

- **Custom Offline On-Device Detector**: Cat detection runs 100% offline using the bundled overhead-fine-tuned YOLO11n FP16 model (`cat_detector_yolo11n_fp16.tflite`) on Google LiteRT at a `0.45` default confidence threshold (~5 Hz, running off the 30 FPS robot ArUco tracking critical path).
- **Robot Self-Exclusion**: Detections overlapping the robot's `1.5x`-expanded ArUco marker footprint are automatically ignored so the robot never targets itself.
- **Manual Mode (Default)**: When a cat is detected, the app highlights the cat on the camera overlay and plays a `100%`-volume random repellent sound (continuing for 15 seconds after the cat leaves view), while the robot only drives where you manually tap inside the calibrated floor quad.
- **Auto Mode**: When a cat is detected inside the calibrated floor quad, the app plays the `100%`-volume repellent sound and automatically drives the robot toward the cat's floor position.
