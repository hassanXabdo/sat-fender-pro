# SatFinder PRO - S4040 native protocol build

This build keeps the native Compose UI and uses the recovered S4040/G-MScreen TCP protocol directly.

## Receiver connection
- Automatic same-network discovery on TCP port 20000.
- Login: request 998 with UUID + `vivid moon lark`, followed by `HANDSHAKE_MOBILE`.
- Startup requests: 14, 15, 11, 16, 19, 3, 30, then 22 and 24.
- GCDH packets are read by their 16-byte header and little-endian compressed payload length; TCP `available()` is not used as a packet boundary.

## Tuning and signal
- 402 = tune.
- 403 = strength/quality.
- 401/405 = search session start/end.
- Satellite and LNB/DiSEqC values are sent with the tune command.

## Frequency lists
- The app contains the recovered local satellite database (96 satellites) and transponder database (2079 entries).
- Request 24 is used when the receiver supplies its TP list; the local database is a guaranteed fallback.
- Changing satellite refreshes the TP selector and selects the first TP for that satellite.
- Frequency/SR fields remain manually editable, with a dropdown arrow beside each field.
