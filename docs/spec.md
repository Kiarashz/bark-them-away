# System Specification: Vision-Guided Robotics Controller (`spec.md`)

## Project Overview
This specification details the architecture, functional requirements, control systems, state management, and testing criteria for a native Android application that serves as a fixed-perspective, vision-guided controller for an Apitor Robot J mobile robot.

The system utilizes an Android smartphone mounted overhead in a stationary position overlooking an indoor floor environment (e.g., kitchen floor). The phone camera processes live video frames in real time to locate and track an ArUco fiducial marker mounted on top of the robot. Using floor-plane homography perspective correction, the app translates 2D image coordinates into real-world metric navigation coordinates. Closed-loop control algorithms (PID / Pure Pursuit) calculate differential motor velocity commands and transmit them via Bluetooth Low Energy (BLE) at 10–20 Hz to drive the robot autonomously from an origin (Point A) to a target destination (Point B).

---

## 1. Architecture & Pipeline Diagram

### 1.1 Conceptual Data Flow Architecture
```
┌─────────────────────────────────────────────────────────────────────────────────────────────────────────────────┐
│                                          Android Host Device (Overhead Camera)                                  │
├─────────────────┬─────────────────────┬─────────────────────────┬──────────────────────┬────────────────────────┤
│  Camera Feed    │   OpenCV Pipeline   │   Homography Transform  │  Closed-Loop Controller│    BLE GATT Driver     │
│  (CameraX/YUV)  │   (ArUco Marker)    │   (Pixel -> Floor Space)│  (PID / Pure Pursuit) │  (Motor Command PWM)   │
│                 │                     │                         │                      │                        │
│  ┌───────────┐  │   ┌──────────────┐  │   ┌─────────────────┐   │   ┌──────────────┐   │   ┌────────────────┐   │
│  │ 1080p @   │  │   │ Tag Detector │  │   │ 3x3 Homography  │   │   │ Cross-Track  │   │   │ Byte Serializer│   │
│  │ 30 FPS    │──┼──>│ (u, v, θ_px) │──┼──>│ Matrix (H)      │───┼──>│ & Heading    │───┼──>│ & BLE Packet   │──┐│
│  └───────────┘  │   └──────────────┘  │   │ (x, y, θ_floor) │   │   │ Error Calc   │   │   │ Writer         │  ││
│                 │                     │   └─────────────────┘   │   └──────────────┘   │   └────────────────┘  ││
└─────────────────┴─────────────────────┴─────────────────────────┴──────────────────────┴───────────────────────┼┘│
                                                                                                                 │
                                                                                                         BLE     │
                                                                                                     Radio Link  │
                                                                                                                 ▼
                                                                                           ┌───────────────────────────┐
                                                                                           │  Apitor Robot J Hardware  │
                                                                                           │  (Lego Differential Drive)│
                                                                                           └───────────────────────────┘
```

### 1.2 Multi-Threaded Concurrency Model
To ensure thread isolation, smooth UI responsiveness (60 FPS rendering), and strict latency constraints, the system architecture separates responsibilities into five dedicated execution contexts:

```
┌────────────────────────────────────────────────────────────────────────────────────────────────────────┐
│                                       Multi-Thread Pipeline Architecture                                │
├───────────────────┬──────────────────────────────┬─────────────────────────────┬───────────────────────┤
│ Context           │ Execution Medium             │ Primary Duties              │ Rate / Target         │
├───────────────────┼──────────────────────────────┼─────────────────────────────┼───────────────────────┤
│ Main / UI Thread  │ Android MainLooper           │ Compose UI, Telemetry HUD,  │ 60 Hz / VSYNC         │
│                   │                              │ Touch Calibration Handles   │                       │
│ Camera Thread     │ CameraX Executing Handler    │ Frame capture, YUV buffer   │ 30 FPS (33.3 ms)      │
│ Vision Thread     │ Coroutine Dispatchers.Default│ OpenCV ArUco Tag Detection, │ 30 FPS (33.3 ms)      │
│                   │                              │ Sub-pixel refinement        │                       │
│ Control Thread    │ Fixed-Rate Ticker (20 Hz)    │ Homography projection,      │ 20 Hz (50.0 ms)       │
│                   │                              │ PID calculation, Watchdog   │                       │
│ BLE Transport     │ SingleThreadExecutor / IO    │ GATT Write Without Response,│ 10–20 Hz (50–100 ms)  │
│                   │                              │ Reconnection Manager        │                       │
└───────────────────┴──────────────────────────────┴─────────────────────────────┴───────────────────────┘
```

---

## 2. Functional Requirements

### 2.1 Camera Stream & Frame Acquisition Pipeline
* **FR-CAM-01 (API Framework):** Use Android CameraX `ImageAnalysis` with `STRATEGY_KEEP_ONLY_LATEST` backpressure strategy to eliminate frame queue buffering delays.
* **FR-CAM-02 (Resolution & Aspect Ratio):** Target 4:3 full-sensor capture resolution ($1280 \times 960$ or $1920 \times 1440$ via `AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY`) in `ImageFormat.YUV_420_888` so neither the top nor the bottom floor region directly underneath the phone is cropped.
* **FR-CAM-03 (Zero-Copy Transfer):** Direct memory buffer access from Android `ImageProxy` to OpenCV `Mat` via native C++ pointer or direct byte buffer extraction without intermediate file storage or bitmap allocation.
* **FR-CAM-04 (Frame Rate):** Maintain continuous background frame acquisition at $\ge 30\text{ FPS}$.
* **FR-CAM-05 (Ultra-Wide 0.5x Zoom Ratio):** Configure CameraX `CameraControl.setLinearZoom(0f)` and observe `CameraInfo.getZoomState()` to apply `CameraControl.setZoomRatio(0.5f.coerceIn(minZoomRatio, maxZoomRatio))` once the Camera2 session reports hardware zoom bounds, ensuring the logical camera switches to the physical ultra-wide lens (`.5x`) to capture the entire room floor area.

### 2.2 Floor-Plane Homography & ArUco Auto-Calibration
* **FR-HOM-01 (Stationary ArUco Auto-Calibration):** Solve the 3D metric floor plane automatically using Camera2 optical intrinsics (`0.5x` ultra-wide physical sub-camera when active) and `1..3` stationary burst-averaged observations of a known-size printed ArUco marker (`10.0 cm` default, `2.0–100.0 cm` configurable) via `Calib3d.solvePnPGeneric(SOLVEPNP_IPPE_SQUARE)`—with zero physical floor rectangle markings required.
* **FR-HOM-02 (Dynamic On-Demand Recalibration):** Calibration is **not a one-time task**. Since the phone position or camera mount perspective may be disturbed or shifted, the system MUST allow the operator to initiate a **Recalibrate Floor** workflow at any time from the UI toolbar. Initiating recalibration halts active navigation and zeroes motors before entering full-screen calibration mode to re-run Auto-Calibration (with optional `1..3` multi-spot refinement) and inspect the `0.5 m` perspective-aligned verification grid.
* **FR-HOM-03 (Decoupled Safe Drive Boundary):** Four draggable corner handles (`B0..B3`) define an independent convex keep-in boundary (safe drive zone) used for tap-to-drive validation, autonomous cat-target containment, and out-of-bounds emergency stops without altering or distorting the auto-calibrated metric floor transform $H$.
* **FR-HOM-04 (Metric Plane Projection Synthesis):** Compile the solved 3D floor plane $(\mathbf{n}, d)$ and camera intrinsics $K$ into a $3 \times 3$ projective homography pair $(H, H^{-1})$ anchored to a fixed floor origin independent of the safe drive boundary handles.
* **FR-HOM-05 (Coordinate Mapping):** Project raw marker image coordinates $(u, v)$ to real-world floor coordinates $(x, y)$ in meters using the projective relation:
  $$\begin{bmatrix} x' \\ y' \\ w \end{bmatrix} = H \cdot \begin{bmatrix} u \\ v \\ 1 \end{bmatrix}, \quad x = \frac{x'}{w}, \quad y = \frac{y'}{w}$$
* **FR-HOM-06 (Heading Transformation):** Transform heading vectors by projecting both the marker center point $P_{\text{center}}(u, v)$ and a forward orientation point $P_{\text{forward}}(u + \cos\theta_{\text{px}}, v + \sin\theta_{\text{px}})$ through $H$ into floor coordinates to compute the true ground heading angle:
  $$\theta_{\text{floor}} = \text{atan2}(y_{\text{forward}} - y_{\text{center}}, x_{\text{forward}} - x_{\text{center}})$$
* **FR-HOM-07 (Calibration Persistence & Reset):** Persist the solved $3 \times 3$ matrix $H$ (lossless IEEE-754 doubles), configured marker side length, and safe drive boundary handles in Schema v2 preferences across app restarts (clearing legacy v1 rectangle calibrations safely). Provide a "Reset" button to clear samples and restore default inset boundary corners.

### 2.3 Fiducial Tag Detection & Pose Estimation
* **FR-DET-01 (Dictionary Support):** Support OpenCV ArUco dictionaries `DICT_4X4_50` or `DICT_6X6_250`.
* **FR-DET-02 (Sub-Pixel Accuracy):** Execute corner refinement (`CornerRefineMethod.CORNER_REFINE_SUBPIX`) to achieve sub-pixel spatial accuracy for marker corners.
* **FR-DET-03 (Pose Extraction):** Calculate marker centroid $(u,v)$ from 4 detected corner points. Determine heading angle $\theta_{\text{px}}$ relative to image axes from the top-edge vector $(c_1 - c_0)$.
* **FR-DET-04 (Filtering):** Apply Exponential Moving Average (EMA) or Kalman Filter smoothing to $(x, y, \theta_{\text{floor}})$ to reduce single-frame detection jitter.

### 2.3.1 Overhead Cat Detection Subsystem
* **FR-CAT-01 (Custom Fine-Tuned Offline Model):** Run the bundled custom overhead-fine-tuned single-class (`"cat"`) YOLO11n FP16 TFLite model (`app/src/main/assets/cat_detector_yolo11n_fp16.tflite`, ~5.07 MB, stored uncompressed) synchronously on-device via Google LiteRT (`com.google.ai.edge.litert:litert`) with 4 CPU threads and zero network dependency.
* **FR-CAT-02 (Direct-Buffer ~5 Hz Conflated Execution):** Extract upright full-color `RGB` (`448 x 448 x 3`, normalized to `[0.0, 1.0]`) at ~5 Hz off the 30 FPS ArUco marker critical path without intermediate `Bitmap` copies or async callback stalls so robot tracking and `< 80 ms` control responsiveness remain unblocked.
* **FR-CAT-03 (Decoding, Thresholding & NMS):** Decode single-class `[cx, cy, w, h, score]` outputs across `[1, 5, N]` and `[1, N, 5]` layouts (auto-normalizing pixel-scaled coordinates), enforce a default confidence threshold of `0.45` (`DetectedCat.MIN_CAT_CONFIDENCE`, configurable), and apply greedy NMS (`0.45` IoU, max `5` candidates per frame).
* **FR-CAT-04 (Safety & Downstream Integration):** Clamp boxes to frame boundaries, reject boxes smaller than `8 px`, exclude any candidate overlapping the robot's `1.5x`-expanded ArUco marker chassis footprint (`>= 15%`), trigger `100%`-volume random repellent audio alerts (with `15 s` holdover) in both Manual and Auto modes, and project `groundContactPx` through homography $H$ to dispatch Waypoint B in Auto Mode.

### 2.4 Waypoint Navigation & Motion Controller
* **FR-NAV-01 (Waypoint Setup):** Support setting Waypoint A (Start) and Waypoint B (Target) via direct screen taps on camera view or floor coordinate input fields.
* **FR-NAV-02 (Target Tolerance):** Configurable arrival tolerance radius $R_{\text{target}}$ (default $0.05\text{ m}$ / $5\text{ cm}$). Navigation state switches to `ARRIVED` when $d = \sqrt{(x_B - x)^2 + (y_B - y)^2} \le R_{\text{target}}$.
* **FR-NAV-03 (Heading & Cross-Track Error Calculation):**
  - Desired heading vector: $\theta_{\text{desired}} = \text{atan2}(y_B - y, x_B - x)$
  - Heading error: $\Delta \theta = \text{normalize\_angle}(\theta_{\text{desired}} - \theta_{\text{floor}}) \in [-\pi, \pi]$
  - Cross-track error $e(t)$: Perpendicular distance from current position $(x, y)$ to line segment $AB$.
* **FR-NAV-04 (Pure Pursuit / PID Controller):**
  - Steering command calculation:
    $$\omega(t) = K_p \cdot \Delta \theta + K_i \cdot \int \Delta \theta \, dt + K_d \cdot \frac{d(\Delta \theta)}{dt} + K_{\text{ct}} \cdot e(t)$$
  - Speed scaling profile:
    - Base cruise speed $V_{\text{cruise}}$ (e.g., $70\%$ effort level).
    - Steering deceleration slowdown factor: $V_{\text{steer}} = V_{\text{cruise}} \cdot \max\left(0.2, 1.0 - k_{\text{turn}} \cdot \left|\frac{\Delta \theta}{\pi}\right|\right)$
    - Approach deceleration ramp within distance threshold $D_{\text{ramp}}$: $V_{\text{target}} = \min\left(V_{\text{steer}}, V_{\text{cruise}} \cdot \frac{d}{D_{\text{ramp}}}\right)$
* **FR-NAV-05 (Differential Motor PWM Mapping):**
  - Left motor effort: $PWM_L = \text{clamp}(V_{\text{target}} - \omega, -100, 100)$
  - Right motor effort: $PWM_R = \text{clamp}(V_{\text{target}} + \omega, -100, 100)$

### 2.5 BLE Subsystem & Apitor Robot J Communication
* **FR-BLE-01 (Device Discovery):** Scan for BLE devices filtering by Apitor Robot J advertisement service UUIDs or device name prefix ("Apitor", "Robot J").
* **FR-BLE-02 (GATT Connection Management):** Connect to target device, discover GATT services, and retrieve the primary motor control characteristic.
* **FR-BLE-03 (Payload Formatting):** Format motor command frame bytes according to the reverse-engineered Apitor BLE protocol:
  - Header: `0xAB, 0xCD` (or protocol specific prefix)
  - Left Motor Speed Byte: Signed int8 $(-100 \dots +100)$ or offset uint8
  - Right Motor Speed Byte: Signed int8 $(-100 \dots +100)$ or offset uint8
  - Checksum Byte: XOR / Sum of payload bytes
* **FR-BLE-04 (Command Rate Limiting & Throttling):** Enforce packet rate limiting to prevent BLE buffer overflow. Maximum write frequency set to 20 Hz (50 ms minimum interval).
* **FR-BLE-05 (GATT Write Type):** Execute writes using `WRITE_TYPE_NO_RESPONSE` to avoid round-trip ACK latency overhead.
* **FR-BLE-06 (Auto-Reconnect & Disconnect Safeguard):** Automatically attempt connection recovery if dropped. Immediately stop navigation and issue alert if GATT disconnects while in `NAVIGATING` state.

### 2.6 UI/UX Overlay & Telemetry HUD
* **FR-UI-01 (Live View & Camera Feed):** Dedicated upper camera preview viewport (`Modifier.weight(1f)`) hosting graphical overlays above the `TelemetryHudPanel` so the HUD panel never occludes the bottom of the camera frame where the robot operates under the phone.
* **FR-UI-02 (Auto-Calibration Grid & Safe Drive Boundary Overlay):** Perspective-projected `0.5 m` metric verification grid during full-screen calibration, captured sample spot indicators (`#1..#3`), and convex 4-corner safe drive boundary (`B0..B3`) with draggable handles whenever recalibration mode is toggled ON.
* **FR-UI-03 (Robot Overlay):** Visual bounding box around detected ArUco tag, tag ID text label, center point indicator, and directional heading arrow.
* **FR-UI-04 (Path & Waypoint Visualization):** Green marker for Point A, Red marker with circle radius for Point B, and dynamic path vector line connecting Robot -> Point B.
* **FR-UI-05 (Telemetry HUD Panel):**
  - Text indicators: Position $(x, y)$, Heading $\theta$, Heading Error $\Delta \theta$, Distance to B, Motor $L/R$ PWM outputs.
  - Performance indicators: Vision Processing FPS, BLE Connection Status, End-to-End Latency Gauge.
* **FR-UI-06 (Action Controls & Recalibration Toolbar):**
  - Buttons: "Recalibrate Floor" (always accessible when not actively navigating), "Set Point A", "Set Point B", "START NAV", "PAUSE", "RESET".
  - Persistent, highly visible "EMERGENCY STOP" button in red.

---

## 3. Non-Functional Requirements

### 3.1 Latency Budget (< 80 ms End-to-End)
```
┌────────────────────────────────────────────────────────────────────────────────────────┐
│                                   Latency Budget Breakdown                             │
├───────────────────────────────────────┬───────────────────┬────────────────────────────┤
│ Pipeline Stage                        │ Target Allocation │ Maximum Threshold          │
├───────────────────────────────────────┼───────────────────┼────────────────────────────┤
│ Camera Capture & YUV Buffer Copy      │ 12 ms             │ 15 ms                      │
│ OpenCV ArUco Detection & Sub-pixel    │ 20 ms             │ 25 ms                      │
│ Homography Transform & PID Control    │ 3 ms              │ 5 ms                       │
│ BLE Packet Serializing & GATT Write   │ 15 ms             │ 20 ms                      │
│ Processing & Scheduling Jitter Margin │ 10 ms             │ 15 ms                      │
├───────────────────────────────────────┼───────────────────┼────────────────────────────┤
│ Total End-to-End Latency              │ 60 ms             │ 80 ms                      │
└───────────────────────────────────────┴───────────────────┴────────────────────────────┘
```

### 3.2 Thermal & Battery Performance
* **NFR-THM-01 (Thermal Listener):** Register Android `PowerManager.OnThermalStatusChangedListener` (API level 29+).
* **NFR-THM-02 (Thermal Throttling Mitigation):** If device thermal state rises to `THERMAL_STATUS_SEVERE` or `THERMAL_STATUS_CRITICAL`:
  - Dynamically downscale image resolution (e.g., 1080p -> 720p).
  - Crop analysis Region of Interest (ROI) centered around last known robot position.
  - Reduce frame processing rate to 15 FPS.
* **NFR-THM-03 (Power Conservation):** Ensure CPU wake locks are managed safely and released immediately upon app pause or background transition.

### 3.3 Reliability & BLE Transmission Buffer Management
* **NFR-REL-01 (Non-Blocking BLE Writes):** Single-element overwrite queue for BLE packets. If new control calculation completes while BLE transport is busy, immediately discard previous unsent output and queue latest state.
* **NFR-REL-02 (Memory Leak Prevention):** Explicitly recycle OpenCV `Mat` objects (`mat.release()`) and Android `ImageProxy` frames (`imageProxy.close()`) in `try-finally` blocks to avoid heap inflation and native memory leaks.

---

## 4. State Machine & Control Loop

### 4.1 State Machine Specification

```
                         ┌─────────────────┐
                         │   DISCONNECTED  │
                         └────────┬────────┘
                                  │ BLE Connect Request
                                  ▼
                         ┌─────────────────┐
                         │    CONNECTING   │
                         └────────┬────────┘
                                  │ GATT Connected & Services Discovered
                                  ▼
                         ┌─────────────────┐
       ┌─────────────────┤   IDLE_UNSET    │◄─────────────────────────────┐
       │                 └────────┬────────┘                              │
       │ Calibrate                │ Homography Calibrated                 │ Reset / Clear
       │ Request / Mode           ▼ & Points A/B Defined                  │ / Recalibrate
       │                 ┌─────────────────┐                              │
       └────────────────►│ READY_CALIBRATED├──────────────────────────────┘
                         └────────┬────────┘
                                  │ Start Navigation Command
                                  ▼
                         ┌─────────────────┐ Marker Lost >300ms ┌─────────────────┐
                         │    NAVIGATING   ├───────────────────►│  TRACKING_LOST  │
                         └───┬─────────┬───┘                    └────────┬────────┘
                             │         │                                 │
         Target Reached      │         │ E-Stop Pressed                  │ Re-detected
         (d <= R_target)     │         │ or BLE Disconnect               │ <= 3.0 sec
                             ▼         ▼                                 ▼
                     ┌──────────┐ ┌──────────────┐             ┌─────────────────┐
                     │ ARRIVED  │ │EMERGENCY_STOP│             │   NAVIGATING    │
                     └──────────┘ └──────────────┘             └─────────────────┘
```

### 4.2 State Table, Triggers, & Guard Conditions

| State | Entry Actions | Exit Actions | Valid Transitions | Safety Guards |
| :--- | :--- | :--- | :--- | :--- |
| **`DISCONNECTED`** | Clear BLE GATT instance, stop control loop timer, update UI HUD. | Start BLE Scanner. | `CONNECTING` | All motor outputs forced to zero (`PWM=0`). |
| **`CONNECTING`** | Show connecting indicator in UI, start 10s connection timeout timer. | Cancel timeout timer. | `IDLE_UNSET`, `DISCONNECTED` | Fallback to `DISCONNECTED` if connection fails or times out. |
| **`IDLE_UNSET`** | Enable calibration UI handles & point set buttons. | Lock calibration handles (when confirmed). | `READY_CALIBRATED`, `DISCONNECTED` | Prevent START NAV action until homography matrix & Waypoints A, B exist. |
| **`READY_CALIBRATED`** | Draw path vector A->B in preview overlay, enable "START NAV", enable "Recalibrate". | Unlock navigation state. | `NAVIGATING`, `IDLE_UNSET`, `DISCONNECTED` | Validate Point A and Point B are within calibrated floor quad bounds. Allow returning to `IDLE_UNSET` for recalibration. |
| **`NAVIGATING`** | Start 20 Hz control loop timer, initialize PID error accumulators, start Watchdog. | Stop control loop timer, reset integral sum. | `TRACKING_LOST`, `ARRIVED`, `EMERGENCY_STOP`, `DISCONNECTED` | Continuous tracking verification; lost marker triggers `TRACKING_LOST`. Recalibrate action safely pauses navigation before unlocking handles. |
| **`TRACKING_LOST`** | Send zero speed `[0, 0]` motor command immediately, start 3.0s re-acquisition timer. | Cancel re-acquisition timer. | `NAVIGATING`, `EMERGENCY_STOP`, `DISCONNECTED` | If marker not re-acquired within 3.0s, transition automatically to `EMERGENCY_STOP`. |
| **`ARRIVED`** | Send zero speed `[0, 0]` motor command, play arrival chime, update telemetry HUD. | Reset navigation variables. | `READY_CALIBRATED`, `IDLE_UNSET` | Confirm arrival condition $d \le R_{\text{target}}$ maintained for 3 consecutive control ticks. |
| **`EMERGENCY_STOP`**| Transmit zero speed `[0,0]` motor command 3x consecutively, lock UI into alert modal. | Require explicit manual operator reset. | `READY_CALIBRATED`, `IDLE_UNSET`, `DISCONNECTED` | Overrides all background processes; drops active navigation execution instantly. |

---

## 5. Edge Cases & Failure Recovery

### 5.1 Optical Occlusion & Interference Handling
* **Interference Causes:** Physical occlusion (person stepping into frame), specular reflections, shadows, tag tilting.
* **Detection Mechanism:** ArUco detector returns 0 tags or tag ID mismatched from expected robot marker ID.
* **Mitigation Protocol:**
  1. **Tick 0 (0 ms):** Marker unobserved. Retain last known position for velocity estimation.
  2. **Tick $T > 300\text{ ms}$:** Watchdog timer fires. Transition state from `NAVIGATING` to `TRACKING_LOST`. Immediately send BLE motor command `PWM_L=0, PWM_R=0`.
  3. **Interval $300\text{ ms} < T \le 3000\text{ ms}$:** Keep motors halted, scan incoming frames continuously for tag re-appearance. If tag re-appears with consistent pose, auto-resume `NAVIGATING`.
  4. **Interval $T > 3000\text{ ms}$:** Trigger `EMERGENCY_STOP` state and notify operator via UI modal banner.

### 5.2 Phone Camera Displacement / Recalibration Mid-Session
* **Symptom:** Overhead phone is bumped or camera angle changes during operation.
* **Mitigation Protocol:**
  * If tracking error or cross-track deviation increases unexpectedly, operator can tap **Recalibrate Floor**.
  * Tapping "Recalibrate Floor" halts any active navigation loop, opens the full-screen ArUco Auto-Calibration overlay, and allows one-tap re-solving of the floor plane (or 2–3 spot refinement) and safe drive boundary adjustment without measuring floor rectangles.

### 5.3 Wheel Slip, Drift & Overshooting
* **Symptom:** Robot loses physical traction on smooth tiles/hardwood floor or overshoots target due to motor momentum.
* **Mitigation Protocols:**
  * **Integral Anti-Windup:** Clamp PID integral sum term to max threshold ($\pm 30\%$ PWM max) to prevent control saturation when stuck.
  * **Angle Divergence Safeguard:** If $|\Delta \theta| > 90^\circ$, temporarily halt forward motion ($V_{\text{target}}=0$) and perform pivot-in-place turn ($PWM_L = -\omega, PWM_R = +\omega$) until robot points toward target within $\pm 20^\circ$.
  * **Overshoot Loop Re-entry:** If robot overshoots Point B ($d > R_{\text{target}}$ after getting close), dynamically re-calculate path vector from current location to B without stopping, scaling motor speed down proportionally.

### 5.4 BLE Packet Drops & Disconnect Mid-Transit
* **Mitigation Protocol:**
  * **Heartbeat Duty Cycle:** Control thread sends motor packets at fixed 20 Hz rate even if speed commands are unchanged.
  * **GATT Disconnect Callback:** Android `BluetoothGattCallback.onConnectionStateChange` handles `STATE_DISCONNECTED`.
  * **Action:** Transition immediately to `DISCONNECTED` state, abort navigation coroutines, display alert snackbar, and execute background auto-reconnect scanning routine.

### 5.5 Out-of-Bounds Detection
* **Mitigation Protocol:**
  * Test if transformed floor coordinate $(x, y)$ lies inside the operator's convex 4-corner **Safe Drive Boundary**.
  * If robot leaves the safe drive boundary, trigger immediate `EMERGENCY_STOP` to avoid driving into walls, furniture, or areas outside fixed camera visibility.

---

## 6. Acceptance Criteria & Verification Checklist

### 6.1 Unit Test Suite
- [ ] **Homography Matrix & Recalibration Test:** Verify matrix calculation and re-calculation when corner handles are repositioned. Ensure forward and inverse projection math updates accurately.
- [ ] **ArUco Detector Test:** Input synthetic image frames containing scaled/rotated ArUco markers; verify detector extracts correct corner coordinates and tag ID.
- [ ] **PID Steering Test:** Provide mock heading errors ($\Delta \theta = +45^\circ, -30^\circ, 0^\circ$); verify calculated differential PWM values ($PWM_L, PWM_R$) match theoretical control equations.
- [ ] **BLE Packet Formatter Test:** Validate generated byte array payloads against reverse-engineered Apitor Robot J binary specification (header bytes, signed motor inputs, checksum calculation).
- [ ] **State Machine Transition Test:** Execute state machine transitions using mock events; verify state safety guards prevent unauthorized transitions (e.g., cannot enter `NAVIGATING` when state is `DISCONNECTED` or homography is uncalibrated).

### 6.2 Integration & Performance Test Suite
- [ ] **Camera-to-Vision Latency Test:** Benchmark frame capture timestamp vs OpenCV detection completion timestamp; confirm total processing time stays under $25\text{ ms}$.
- [ ] **BLE Throughput & Rate Limit Test:** Stress test GATT writer at 20 Hz over a 10-minute continuous run; verify 0 GATT buffer overflow errors (`GATT_INSUFFICIENT_RESOURCES`).
- [ ] **Watchdog Timeout Test:** Cover ArUco tag physically during active navigation; verify motor zero command (`PWM=0`) is transmitted via BLE within $300\text{ ms} \pm 20\text{ ms}$.
- [ ] **Dynamic Recalibration Integration Test:** Move camera position, tap "Recalibrate Floor", drag corner handles to match new perspective, confirm navigation resumes accurately without app restart.
- [ ] **End-to-End Navigation Field Test:** Place robot at Point A and set Point B $1.5\text{ m}$ away; verify robot navigates autonomously and stops within $5\text{ cm}$ radius of Point B in $10/10$ consecutive test runs.

---

## 7. Structural Outline for Implementation Plan (`plan.md`)

The following structural outline defines the phased implementation roadmap, milestone deliverables, and testing checkpoints for executing this system:

### Phase 1: Environment Setup, Dependencies & Core Architecture
* **Task 1.1:** Gradle dependency integration (CameraX, OpenCV Android SDK, Jetpack Compose, Kotlin Coroutines, Navigation).
* **Task 1.2:** Application permissions infrastructure (Camera, Bluetooth Scan/Connect, Location).
* **Task 1.3:** Core domain model definitions (Pose, Point2D, MotorCommand, Telemetry, SystemState).
* **Deliverable:** Compiling Android project with modular packages and permission handling.

### Phase 2: BLE Communication Subsystem & Hardware Protocol Driver
* **Task 2.1:** BLE Scanner & GATT Connection Manager implementation using Kotlin Flows/Coroutines.
* **Task 2.2:** Reverse-engineered Apitor Robot J packet serializer and byte checksum generator.
* **Task 2.3:** Rate-limited BLE packet queue writer (20 Hz dispatch rate).
* **Deliverable:** Standalone unit tests verifying packet serialization; hardware integration test verifying motor movement via manual slider controls in debug UI.

### Phase 3: Vision Processing Pipeline & Tag Detection
* **Task 3.1:** CameraX `ImageAnalysis` analyzer pipeline setup with `YUV_420_888` to OpenCV `Mat` conversion.
* **Task 3.2:** ArUco tag detector implementation (`DICT_4X4_50`), corner extraction, and pose calculation.
* **Task 3.3:** Frame rate benchmark and thread isolation verification.
* **Deliverable:** Live camera view rendering bounding boxes and heading arrows over detected ArUco tags at $\ge 30\text{ FPS}$.

### Phase 4: Floor-Plane Homography Subsystem & Dynamic Recalibration
* **Task 4.1:** Interactive 4-point calibration UI handles overlay in Compose with real-time drag support.
* **Task 4.2:** On-demand "Recalibrate Floor" button & state transition logic.
* **Task 4.3:** OpenCV perspective matrix solver (`getPerspectiveTransform`) and point transformation utility.
* **Task 4.4:** Heading vector transformation & coordinate normalization math.
* **Deliverable:** Interactive calibration screen mapping camera pixels to floor coordinates with instant on-demand recalibration support and passing unit tests.

### Phase 5: Closed-Loop Motion Controller & State Machine
* **Task 5.1:** State Machine implementation (`StateFlow` driven, enforcing state triggers & guards).
* **Task 5.2:** Pure Pursuit / PID steering controller math implementation (heading error, cross-track error, differential PWM calculator).
* **Task 5.3:** Watchdog timer (300 ms optical loss check) and safety stop routines.
* **Deliverable:** Complete navigation logic unit tests passing with mock telemetry inputs.

### Phase 6: UI/UX Overlay, Telemetry HUD & E-Stop Integration
* **Task 6.1:** Camera preview overlay integrating path vector line, Waypoints A/B markers, dynamic calibration handles, and robot position graphics.
* **Task 6.2:** Real-time Telemetry HUD overlay displaying speed, heading error, distance to destination, FPS, and latency gauge.
* **Task 6.3:** Immediate Emergency Stop (E-Stop) UI action button and state modal overlay.
* **Deliverable:** Functional UI layer wired to underlying view models and state flow pipelines.

### Phase 7: Full System Integration, Tuning & Field Validation
* **Task 7.1:** End-to-end integration of Camera -> OpenCV -> Homography -> PID Controller -> BLE Writer.
* **Task 7.2:** PID parameter tuning ($K_p, K_i, K_d, K_{\text{ct}}$) on physical Apitor Robot J on target floor surface.
* **Task 7.3:** Latency profiling, thermal monitoring, and verification against acceptance test checklist.
* **Deliverable:** Production-ready app achieving autonomous navigation from Point A to Point B meeting all functional, non-functional, and safety requirements.
