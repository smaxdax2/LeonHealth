# Leon Health — Read-Only Car Health & GPS Test-Drive Analyzer

A standalone, **100% read-only** Android app built specifically for the **2015 Seat Leon ST (5F / MQB) 2.0 TDI 184 PS / 135 kW (HSN 7593 / TSN AJM000697, EA288 CUNA/CUPA, 6-Speed Manual)**.

## Core Capabilities

1. **Strictly Read-Only Safety Architecture**
   - Enforces a command whitelist inside the Bluetooth OBD2 layer: only read-only OBD-II (`01`, `02`, `03`, `07`, `09`, `0A`), diagnostic session (`1001`, `1003`), read UDS DTC (`19`), read data by ID (`22`), TesterPresent (`3E`), and ELM327 `AT` commands are permitted.
   - Zero write (`2E`), clear-DTC (`04`/`14`), routine (`31`), coding, security-access (`27`), or ECU reset (`11`) commands exist anywhere in the app.

2. **Phase 1 — Static Multi-ECU MQB Health Snapshot**
   - Scans stored, pending, permanent, and VAG UDS manufacturer DTCs across reachable Seat Leon 5F (MQB) ECUs:
     - Engine ECU / J623 (`7E0/7E8`): Mode `03`, `07`, `0A`, Freeze Frame (`02`), UDS `1902FF` / `19028F` / `190209`, VAG Part No (`22F187`) & SW Version (`22F189`)
     - CAN Gateway / J533 (`710/77A`), Central Electronics / BCM (`70E/778`), ABS/ESC (`713/77D`), Instrument Cluster (`714/77E`), Power Steering / EPS (`712/77C`), Airbag / SRS (`715/77F`), HVAC / Climatronic (`746/7B0`)
   - Reads VIN (`0902`), ECU Calibration ID (`0904`), MIL & Readiness Monitors (`0101`), Distance with MIL (`0121`), Distance & Warm-ups since DTC clear (`0131`, `0130`), and Supported Mode 01 PID Bitmaps (`0100`..`0180`).
   - Captures resting battery voltage (`ATRV`) and EA288 DPF baseline: Calculated Soot (`22114F`/`22208B`), Measured Soot (`22114E`/`22208C`), Oil Ash Residue (`22178C`), and Distance Since Last Regen (`221156`).

3. **Phase 2 — Live Test-Drive Telemetry + Privacy-Safe Phone GPS Motion Profile (~1 Hz)**
   - Automatically logs all supported EA288 engine, cooling/water-pump, oil temperature (`015C`), VTG turbo/boost, water-to-air intercooler intake temperature, common-rail pressure (up to ~2000 bar), EGR/MAF, DPF soot, DPF differential pressure (`017A`), DPF inlet/outlet temps (`017C`), and 12V smart-alternator metrics.
   - Tracks phone GPS motion profile **without storing private home lat/lon coordinates**:
     - `gps_speed_kmh`, `gps_altitude_m`, `gps_grade_pct` (uphill/downhill slope), `gps_accel_mps2`, `gps_dist_km`, and `motion_phase` (`STOPPED`, `ACCEL`, `CRUISE`, `DECEL`), plus total standstill vs. moving time.
   - Driver event marker buttons: `Idle Warm`, `Hard Accel`, `Steady Cruise`, `Issue / Noise`.

4. **Phase 3 — Post-Drive DTC Rescan & One-Tap Gemini Health Report**
   - Re-scans all MQB ECUs after the drive to detect faults triggered while warm.
   - Saves a single AI-ready CSV report in **`Downloads/LeonHealth/`** and opens Android's Share menu straight to the **Gemini app** with a comprehensive VAG EA288 2.0 TDI 184 PS car-health scorecard prompt.
