# Connect fix (like working remote)

## Changes
1. **AutoDiscovery**: real probe (login 998 + Android + uuid), validate GCDH/JSON, last IP memory, hotspot subnets (192.168.43 / 137).
2. **ReceiverClient**: login `Android` (not vivid moon lark); HANDSHAKE optional; connect succeeds after login (request 14 no longer hard-fail).
3. **MainActivity**: saves last IP on success; shows host in status.

## version
versionCode=4 · versionName=1.3.0
