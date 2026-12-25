#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
SAT Finder Pro - Frequency Scan only (402 tune + 403 signal)
No external dependencies required.
"""

import json
import os
import socket
import threading
import time
import zlib
from http.server import HTTPServer, BaseHTTPRequestHandler
from urllib.parse import urlparse, parse_qs
from typing import Optional, Dict, List, Any, Callable

HOST = "0.0.0.0"
PORT = 5050
STATIC_DIR = os.path.join(os.path.dirname(__file__), "static")
TEMPLATE_DIR = os.path.join(os.path.dirname(__file__), "templates")
DATA_DIR = os.path.join(os.path.dirname(__file__), "data")

def load_json_data(name, default=None):
    fpath = os.path.join(DATA_DIR, name)
    if os.path.isfile(fpath):
        with open(fpath, "r", encoding="utf-8") as f:
            return json.load(f)
    return default if default is not None else []

FALLBACK_SATELLITES = load_json_data("satellites.json", [])
FALLBACK_TRANSPONDERS = load_json_data("transponders.json", [])
print(f"[INIT] Loaded fallback: {len(FALLBACK_SATELLITES)} satellites, {len(FALLBACK_TRANSPONDERS)} TPs")

# ============================================================
# Protocol Client
# ============================================================

class GCDHClient:
    def __init__(self, host: str = "192.168.1.10", port: int = 20000, timeout: float = 5.0):
        self.host = host
        self.port = port
        self.timeout = timeout
        self.sock: Optional[socket.socket] = None
        self.connected = False
        self.lock = threading.Lock()
        self.last_signal = {"q": 0, "s": 0, "locked": False}
        self.satellites: List[Dict] = list(FALLBACK_SATELLITES)
        self.transponders: List[Dict] = list(FALLBACK_TRANSPONDERS)
        self.device_info: Dict = {}
        self._stop_monitor = False

    def connect(self) -> bool:
        try:
            self.sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
            self.sock.settimeout(self.timeout)
            self.sock.connect((self.host, self.port))
            self._do_login()
            self.connected = True
            self.get_device_info()
            self.get_satellites()
            return True
        except Exception as e:
            print(f"[ERROR] Connection failed: {e}")
            self.connected = False
            return False

    def _frame(self, payload: str) -> bytes:
        """StartXXXXXXXEnd framing required by receiver"""
        data = payload.encode("utf-8")
        return f"Start{len(data):07d}End".encode("ascii") + data

    def _do_login(self):
        """Real login + HANDSHAKE from SAT Chef capture"""
        import uuid as uuid_mod
        mac = "92:2e:f5:1a:36:9a"
        uid = str(uuid_mod.uuid4()) + "-" + mac
        xml = (
            "<?xml version=\'1.0\' encoding=\'UTF-8\' standalone=\'yes\' ?>"
            "<Command request=\"998\"><data>vivid moon lark</data>"
            f"<uuid>{uid}</uuid></Command>"
        )
        try:
            framed = f"Start{len(xml):07d}End".encode("ascii") + xml.encode("utf-8")
            self.sock.sendall(framed)
            self.sock.settimeout(3.0)
            try:
                resp = self.sock.recv(4096)
                print(f"[LOGIN] resp len={len(resp)}")
            except socket.timeout:
                pass
            self.sock.sendall(b"HANDSHAKE_MOBILE")
            try:
                resp2 = self.sock.recv(4096)
                print(f"[HANDSHAKE] resp len={len(resp2)}")
            except socket.timeout:
                pass
            self.sock.settimeout(self.timeout)
        except Exception as e:
            print(f"[LOGIN] error: {e}")

    def _send_json(self, obj: dict):
        """Send JSON with Start/End frame"""
        payload = json.dumps(obj, ensure_ascii=False, separators=(",", ":"))
        framed = f"Start{len(payload):07d}End".encode("ascii") + payload.encode("utf-8")
        if self.sock:
            self.sock.sendall(framed)
            print(f"→ {obj}")

    def _recv_response(self, max_size: int = 2 * 1024 * 1024) -> Optional[Any]:
        if not self.sock:
            return None
        try:
            self.sock.settimeout(self.timeout)
            chunks = []
            total = 0
            while total < max_size:
                try:
                    chunk = self.sock.recv(8192)
                    if not chunk:
                        break
                    chunks.append(chunk)
                    total += len(chunk)
                    data = b"".join(chunks)
                    if data.startswith(b"GCDH") and len(data) > 20:
                        parsed = self._parse_packet(data)
                        if parsed is not None:
                            return parsed
                    if data.strip().startswith((b"{", b"[")):
                        try:
                            return json.loads(data.decode("utf-8", errors="ignore"))
                        except Exception:
                            pass
                except socket.timeout:
                    break
            data = b"".join(chunks)
            if not data:
                return None
            return self._parse_packet(data)
        except Exception as e:
            print(f"[ERROR] Recv: {e}")
            return None

    def _parse_packet(self, data: bytes) -> Optional[Any]:
        try:
            if data.startswith(b"GCDH"):
                for offset in (16, 12, 8, 4, 20):
                    try:
                        decompressed = zlib.decompress(data[offset:])
                        text = decompressed.decode("utf-8", errors="ignore").strip()
                        if text.startswith(("[", "{")):
                            return json.loads(text)
                        return text
                    except Exception:
                        continue
            try:
                decompressed = zlib.decompress(data)
                return json.loads(decompressed.decode("utf-8", errors="ignore"))
            except Exception:
                pass
            try:
                return json.loads(data.decode("utf-8", errors="ignore"))
            except Exception:
                pass
            return data.decode("utf-8", errors="ignore")
        except Exception:
            return None

    def request(self, req: Dict, retries: int = 2) -> Optional[Any]:
        with self.lock:
            for _ in range(retries + 1):
                try:
                    self._send_json(req)
                    resp = self._recv_response()
                    if resp is not None:
                        return resp
                except Exception:
                    time.sleep(0.4)
            return None

    def get_device_info(self) -> Dict:
        resp = self.request({"request": "14"})
        if isinstance(resp, list) and resp:
            self.device_info = resp[0]
        elif isinstance(resp, dict):
            self.device_info = resp
        return self.device_info

    def get_satellites(self) -> List[Dict]:
        resp = self.request({"request": "22"})
        if isinstance(resp, list):
            self.satellites = resp
            print(f"[INFO] Loaded {len(self.satellites)} satellites")
        return self.satellites

    def get_transponders(self) -> List[Dict]:
        resp = self.request({"request": "24"})
        if isinstance(resp, list):
            self.transponders = resp
            print(f"[INFO] Loaded {len(self.transponders)} transponders")
        return self.transponders

    def set_frequency(self, freq: int, sr: int = 27500, pol: str = "H",
                      sat_index: int = 0, fec: int = 0,
                      sat_angle: int = 70, sat_direction: int = 1,
                      lnb_type: str = "Universal", lnb_type_index: int = 0,
                      diseqc: str = "None", diseqc_index: int = 0) -> bool:
        """Tune using request 402 (main search/tune code)"""
        vertical = 0 if str(pol).upper().startswith("H") else 1
        # Map diseqc string to index
        diseqc_map = {"None": 0, "DiSEqC": 0, "Port 1": 1, "Port 2": 2, "Port 3": 3, "Port 4": 4}
        d_idx = diseqc_map.get(str(diseqc), int(diseqc_index) if diseqc_index else 0)
        d_str = "None" if d_idx == 0 and str(diseqc) in ("None", "DiSEqC") else str(diseqc)
        cmd = {
            "request": "402",
            "sat_angle": int(sat_angle),
            "sat_direction": int(sat_direction),
            "cur_tuned_freq": int(freq),
            "request_sym": int(sr),
            "vertical_polor": vertical,
            "lnb_type_string": str(lnb_type or "Universal"),
            "lnb_type_index": int(lnb_type_index or 0),
            "lnb_power_string": "On",
            "lnb_power_index": 1,
            "22K_string": "Auto",
            "22K_index": 0,
            "diseqc10_string": d_str if d_str != "DiSEqC" else "None",
            "diseqc10_index": int(d_idx)
        }
        resp = self.request(cmd)
        return resp is not None

    def search_begin(self):
        """401 — start search / tuning session"""
        return self.request({"request": "401"})

    def search_end(self):
        """405 — end / confirm search"""
        return self.request({"request": "405"})

    def get_signal(self) -> dict:
        """403 — signal status strength/quality"""
        resp = self.request({"request": "403"})
        q = s = 0
        if isinstance(resp, list) and resp and isinstance(resp[0], dict):
            s = int(resp[0].get("strength", 0) or 0)
            q = int(resp[0].get("quality", 0) or 0)
        elif isinstance(resp, dict):
            s = int(resp.get("strength", 0) or 0)
            q = int(resp.get("quality", 0) or 0)
        self.last_signal = {
            "q": min(100, max(0, q)),
            "s": min(100, max(0, s)),
            "locked": q > 10,
            "raw": resp
        }
        return self.last_signal

    def _extract_signal(self, resp: Any):
        q = s = None
        if isinstance(resp, dict):
            for k, v in resp.items():
                kl = str(k).lower()
                if any(x in kl for x in ("quality", "q", "ber")):
                    try:
                        q = int(float(v))
                    except Exception:
                        pass
                if any(x in kl for x in ("strength", "signal", "s", "level")):
                    try:
                        s = int(float(v))
                    except Exception:
                        pass
        elif isinstance(resp, list) and resp:
            return self._extract_signal(resp[0])
        return q, s

    def start_blind_scan(self, start_freq=10700, end_freq=12750, step=5, pol="H"):
        pol_val = 0 if pol.upper().startswith("H") else 1
        cmds = [
            {"request": "blind_scan", "StartFreq": start_freq, "EndFreq": end_freq, "Step": step, "POL": pol_val},
            {"request": "40", "Start": str(start_freq), "End": str(end_freq), "Polarity": str(pol_val)},
        ]
        for cmd in cmds:
            resp = self.request(cmd)
            if resp is not None:
                return {"status": "started", "cmd": cmd}
        return {"status": "probe_mode"}

    def disconnect(self):
        self.connected = False
        if self.sock:
            try:
                self.sock.close()
            except Exception:
                pass
            self.sock = None


client = GCDHClient()
scan_state = {
    "running": False,
    "type": None,
    "progress": 0,
    "found": [],
    "current_freq": 0,
    "message": ""
}
scan_lock = threading.Lock()


# ============================================================
# HTTP Handler
# ============================================================

class Handler(BaseHTTPRequestHandler):
    def log_message(self, format, *args):
        print(f"[HTTP] {args[0]}")

    def _send(self, code=200, body=b"", content_type="text/html; charset=utf-8"):
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type")
        self.end_headers()
        self.wfile.write(body)

    def _json(self, obj, code=200):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self._send(code, body, "application/json; charset=utf-8")

    def _read_json(self):
        length = int(self.headers.get("Content-Length", 0))
        if length == 0:
            return {}
        raw = self.rfile.read(length)
        try:
            return json.loads(raw.decode("utf-8"))
        except Exception:
            return {}

    def do_OPTIONS(self):
        self._send(204, b"")

    def do_GET(self):
        parsed = urlparse(self.path)
        path = parsed.path

        if path == "/" or path == "/index.html":
            with open(os.path.join(TEMPLATE_DIR, "index.html"), "rb") as f:
                self._send(200, f.read())
            return

        if path.startswith("/static/"):
            rel = path[len("/static/"):]
            fpath = os.path.join(STATIC_DIR, rel)
            if os.path.isfile(fpath):
                ctype = "text/css" if rel.endswith(".css") else \
                        "application/javascript" if rel.endswith(".js") else \
                        "application/octet-stream"
                with open(fpath, "rb") as f:
                    self._send(200, f.read(), ctype)
                return
            self._send(404, b"Not found")
            return

        # API
        if path == "/api/status":
            self._json({
                "connected": client.connected,
                "device": client.device_info,
                "signal": client.last_signal,
                "satellites_count": len(client.satellites),
                "tp_count": len(client.transponders),
                "scan": scan_state
            })
            return

        if path == "/api/satellites":
            if client.connected and not client.satellites:
                client.get_satellites()
            sats = client.satellites if client.satellites else FALLBACK_SATELLITES
            result = []
            for s in sats:
                sat = dict(s)
                angle = sat.get("SatAngle", 0)
                # Most firmwares store angle * 10
                disp = angle / 10.0 if angle else 0
                direction = "غرب" if sat.get("SatDir", 0) == 1 else "شرق"
                name = sat.get("SatName", "Unknown").strip()
                sat["display"] = f"{name} ({disp:.1f}° {direction})"
                sat["display_angle"] = disp
                result.append(sat)
            self._json(result)
            return

        if path == "/api/transponders":
            qs = parse_qs(parsed.query)
            sat_index = qs.get("sat_index", [None])[0]
            if not client.transponders and client.connected:
                client.get_transponders()
            tps = client.transponders
            if sat_index is not None:
                try:
                    si = int(sat_index)
                    tps = [t for t in tps if t.get("SatIndex") == si]
                except Exception:
                    pass
            self._json(tps)
            return

        if path == "/api/signal":
            if client.connected:
                sig = client.get_signal()
            else:
                sig = {"q": 0, "s": 0, "locked": False, "simulated": True}
            self._json(sig)
            return

        if path == "/api/search/status":
            self._json(scan_state)
            return

        self._send(404, b"Not found")

    def do_POST(self):
        parsed = urlparse(self.path)
        path = parsed.path
        data = self._read_json()

        if path == "/api/connect":
            host = data.get("host", "192.168.1.10")
            port = int(data.get("port", 20000))
            client.host = host
            client.port = port
            ok = client.connect()
            info = {
                "connected": ok,
                "host": host,
                "port": port,
                "device": client.device_info,
                "satellites_count": len(client.satellites),
                "tp_count": len(client.transponders)
            }
            self._json(info)
            return

        if path == "/api/disconnect":
            client.disconnect()
            self._json({"connected": False})
            return

        if path == "/api/tune":
            freq = int(data.get("freq", 11651))
            sr = int(data.get("sr", 27500))
            pol = data.get("pol", "H")
            sat_index = int(data.get("sat_index", 0))
            sat_angle = int(data.get("sat_angle", 70))
            sat_direction = int(data.get("sat_direction", 1))
            lnb_type = data.get("lnb_type", "Universal")
            diseqc = data.get("diseqc", "None")
            ok = client.set_frequency(
                freq, sr, pol, sat_index,
                sat_angle=sat_angle, sat_direction=sat_direction,
                lnb_type=lnb_type, diseqc=diseqc
            )
            time.sleep(0.4)
            sig = client.get_signal()
            self._json({"ok": ok, "signal": sig})
            return

        if path == "/api/search/start":
            if not client.connected:
                self._json({"error": "غير متصل بالرسيفر"}, 400)
                return
            with scan_lock:
                if scan_state["running"]:
                    self._json({"error": "بحث جارٍ بالفعل"}, 400)
                    return
                scan_state.update({
                    "running": True, "progress": 0, "found": [],
                    "current_freq": 0, "message": "مسح الترددات 402..."
                })

            # ===== مسح تردد فقط عبر 402 + 403 (لا Blind/NIT/عشوائي) =====
            start_freq = int(data.get("start_freq", 10700))
            end_freq = int(data.get("end_freq", 12750))
            step = int(data.get("step", 10))
            if step < 1:
                step = 10
            srs_raw = data.get("srs") or data.get("sr") or "27500,22000,30000,35000,20000,15000,10000,7500,4000,5000,6000,8000,9000,12000,18000"
            if isinstance(srs_raw, list):
                srs = [int(x) for x in srs_raw]
            else:
                srs = [int(x.strip()) for x in str(srs_raw).split(",") if str(x).strip()]
            if not srs:
                srs = [27500]
            pols_raw = data.get("pols") or data.get("pol") or "H,V"
            if isinstance(pols_raw, list):
                pols = [str(x).upper() for x in pols_raw]
            else:
                pols = [x.strip().upper() for x in str(pols_raw).split(",") if x.strip()]
            if not pols:
                pols = ["H", "V"]
            sat_index = int(data.get("sat_index", 0))
            sat_angle = int(data.get("sat_angle", 70))
            sat_direction = int(data.get("sat_direction", 1))
            lnb_type = data.get("lnb_type", "Universal")
            diseqc = data.get("diseqc", "None")
            min_q = int(data.get("min_q", 15))
            settle = float(data.get("settle", 0.55))

            targets = []
            for f in range(start_freq, end_freq + 1, step):
                for sr in srs:
                    for pol in pols:
                        targets.append((f, sr, pol))
            total = max(1, len(targets))

            def run_search():
                found = []
                try:
                    try:
                        client.search_begin()  # 401
                    except Exception:
                        pass
                    time.sleep(0.15)
                    for i, (f, sr, pol) in enumerate(targets):
                        if not scan_state["running"]:
                            break
                        try:
                            client.set_frequency(
                                f, sr, pol, sat_index,
                                sat_angle=sat_angle, sat_direction=sat_direction,
                                lnb_type=lnb_type, diseqc=diseqc
                            )
                        except Exception as e:
                            print(f"[SCAN] tune error {f}: {e}")
                        time.sleep(settle)
                        sig = client.get_signal()
                        q = int(sig.get("q", 0) or 0)
                        s = int(sig.get("s", 0) or 0)
                        entry = {
                            "freq": f, "sr": sr, "pol": pol,
                            "q": q, "s": s, "locked": q >= min_q
                        }
                        with scan_lock:
                            scan_state["progress"] = int((i + 1) / total * 100)
                            scan_state["current_freq"] = f
                            scan_state["message"] = (
                                f"402: {f} MHz SR={sr} {pol} — S:{s}% Q:{q}%"
                                + (" LOCK" if entry["locked"] else "")
                            )
                            if entry["locked"] or q > 5:
                                # حدّث/أضف أفضل نتيجة لنفس التردد+استقطاب
                                key = (f, pol, sr)
                                replaced = False
                                for j, old in enumerate(found):
                                    if (old["freq"], old["pol"], old["sr"]) == key:
                                        if q >= old.get("q", 0):
                                            found[j] = entry
                                        replaced = True
                                        break
                                if not replaced and (entry["locked"] or q >= min_q):
                                    found.append(entry)
                                scan_state["found"] = found[:]
                    try:
                        client.search_end()
                    except Exception:
                        pass
                except Exception as e:
                    with scan_lock:
                        scan_state["message"] = f"خطأ: {e}"
                finally:
                    with scan_lock:
                        scan_state["running"] = False
                        scan_state["progress"] = 100
                        scan_state["found"] = found[:]
                        locks = sum(1 for x in found if x.get("locked"))
                        scan_state["message"] = f"انتهى — أقفال: {locks} / نتائج: {len(found)}"

            threading.Thread(target=run_search, daemon=True).start()
            self._json({
                "started": True,
                "type": "freq_scan_402",
                "targets": total,
                "start_freq": start_freq,
                "end_freq": end_freq,
                "step": step,
                "srs": srs,
                "pols": pols,
            })
            return

        if path == "/api/search/stop":
            with scan_lock:
                scan_state["running"] = False
                scan_state["message"] = "تم إيقاف البحث"
            try:
                client.search_end()
            except Exception:
                pass
            self._json({"stopped": True})
            return

        self._send(404, b"Not found")


# ============================================================
# Main
# ============================================================

def main():
    print("=" * 55)
    print("  SAT Finder Pro  |  مسح الترددات 402+403 فقط")
    print("=" * 55)
    print(f"  افتح المتصفح على:  http://127.0.0.1:{PORT}")
    print(f"  أو من الشبكة:     http://<IP-هذا-الجهاز>:{PORT}")
    print("=" * 55)
    server = HTTPServer((HOST, PORT), Handler)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nتم الإيقاف.")
        client.disconnect()
        server.server_close()


if __name__ == "__main__":
    main()
