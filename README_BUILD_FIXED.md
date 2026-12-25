# SAT_F — build-fixed project

This is the complete SAT_F Android project with the original satellite/transponder assets and UI structure.

Build fixes included:
- Correct Compose imports for StrokeCap and KeyboardOptions.
- Correct JSONArray.length() usage.
- Removed duplicate Java/Kotlin activity/client/discovery classes.
- Fixed ActionButton parameter-name collision.
- Fixed transponder selector callback wiring.
- Added frequency and symbol-rate selectors using the per-satellite transponder database.
- Fixed ReceiverClient US_ASCII typo.
- Improved TCP packet accumulation and automatic LAN/hotspot discovery.

The active implementation is Kotlin/Compose. The receiver protocol path remains request 998 login, 14/22 information, 402 tune, and 403 signal.
