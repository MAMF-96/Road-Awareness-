#!/usr/bin/env python3
"""Drive the emulator's GPS along a route and take screenshots on the way.

Usage: drive.py ROUTE_CSV OUT_DIR SPEED_KMH DURATION_S SHOT_EVERY_S

ROUTE_CSV: lines "lat,lon" ('#' lines are comments). The emulator gets one
`adb emu geo fix` per second, moving SPEED_KMH along the route; it stops at the
route's end or after DURATION_S seconds. A screenshot is saved every SHOT_EVERY_S.
"""
import math
import subprocess
import sys
import time


def dist_m(a, b):
    la1, lo1, la2, lo2 = map(math.radians, (*a, *b))
    x = (lo2 - lo1) * math.cos((la1 + la2) / 2)
    return 6371000 * math.hypot(x, la2 - la1)


def bearing(a, b):
    la1, lo1, la2, lo2 = map(math.radians, (*a, *b))
    y = math.sin(lo2 - lo1) * math.cos(la2)
    x = math.cos(la1) * math.sin(la2) - math.sin(la1) * math.cos(la2) * math.cos(lo2 - lo1)
    return (math.degrees(math.atan2(y, x)) + 360) % 360


def load(path):
    pts = []
    for line in open(path, encoding="utf-8"):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        lat, lon = map(float, line.split(",")[:2])
        pts.append((lat, lon))
    if len(pts) < 2:
        sys.exit("route needs at least 2 points")
    return pts


def point_at(pts, cum, s):
    for i in range(1, len(pts)):
        if cum[i] >= s:
            seg = cum[i] - cum[i - 1] or 1
            t = (s - cum[i - 1]) / seg
            a, b = pts[i - 1], pts[i]
            return (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t), bearing(a, b)
    return pts[-1], bearing(pts[-2], pts[-1])


def adb(*args, **kw):
    return subprocess.run(["adb", *args], check=False, **kw)


def main():
    route, out, speed_kmh, duration, shot_every = sys.argv[1:6]
    speed = float(speed_kmh) / 3.6
    duration, shot_every = float(duration), float(shot_every)
    pts = load(route)
    cum = [0.0]
    for i in range(1, len(pts)):
        cum.append(cum[-1] + dist_m(pts[i - 1], pts[i]))
    total = cum[-1]
    print(f"route {total:.0f} m, {speed_kmh} km/h, up to {duration:.0f} s", flush=True)

    knots = speed * 1.943844
    start = time.time()
    next_shot = 0.0
    shot = 0
    log = open(f"{out}/gps-track.csv", "w")
    log.write("t_s,lat,lon,bearing\n")
    while True:
        t = time.time() - start
        s = min(speed * t, total)
        (lat, lon), brg = point_at(pts, cum, s)
        # geo fix takes longitude first; altitude, satellites, velocity (knots)
        adb("emu", "geo", "fix", f"{lon:.7f}", f"{lat:.7f}", "70", "10", f"{knots:.2f}",
            stdout=subprocess.DEVNULL)
        log.write(f"{t:.1f},{lat:.7f},{lon:.7f},{brg:.0f}\n")
        if t >= next_shot:
            with open(f"{out}/shot-{shot:03d}-{int(t):04d}s.png", "wb") as f:
                adb("exec-out", "screencap", "-p", stdout=f)
            shot += 1
            next_shot += shot_every
        if s >= total or t >= duration:
            break
        time.sleep(max(0.0, 1.0 - ((time.time() - start) - t)))
    log.close()
    print(f"done after {time.time() - start:.0f} s, {s:.0f} m, {shot} screenshots", flush=True)


if __name__ == "__main__":
    main()
