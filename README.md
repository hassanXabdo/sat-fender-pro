# SatFinder PRO — Android exact-interface port

This project starts from the supplied `SAT_Finder_Pro_FreqScan402-1.zip` and preserves the original HTML/CSS UI locally inside an Android APK. No browser, Flask/Python server, or external web server is required at runtime.

## Preserved interface
The original `index.html`, `style.css`, labels, three-column layout, gauge, meters, controls, scan controls and result presentation are used as the visual base. The original Python project is kept in the repository for protocol/reference comparison.

## Android-only connection change
Manual IP entry is removed from the connection workflow. The Android app automatically scans the current Wi-Fi /24 subnet for TCP port 20000, validates the receiver using the original GCDH login + request 14, then loads request 22 satellites and polls request 403 signal data.

Original receiver commands retained:
- 998 login / handshake
- 14 device information
- 22 satellites
- 24 transponders
- 401 search begin
- 402 tune
- 403 signal
- 405 search end

Search uses the same 402 + 403 approach from the supplied server implementation.

## Build
GitHub Actions uses JDK 17 and Gradle 8.13. Run `Build SatFinder PRO APK` and download the `SatFinder-PRO-Exact-Android-debug` artifact.
