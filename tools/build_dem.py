#!/usr/bin/env python3
"""Pack CGIAR SRTM 5x5-degree GeoTIFF tiles into the app's compact elevation grid (dem.bin).

Format (little endian): magic 'MDEM', int32 version=1, float64 west, south, east, north,
int32 cols, int32 rows, then rows*cols int16 metres, north row first. -32768 = no data.
Usage: build_dem.py <dir with srtm_XX_YY.zip> <out/dem.bin> west south east north [arcsec]
Data: CGIAR-CSI SRTM 90m v4.1 (Jarvis et al. 2008), NASA SRTM.
"""
import io, math, struct, sys, zipfile, glob
import numpy as np
import tifffile

src, dst = sys.argv[1], sys.argv[2]
west, south, east, north = map(float, sys.argv[3:7])
arcsec = float(sys.argv[7]) if len(sys.argv) > 7 else 3.0
step = arcsec / 3600.0
cols = int(round((east - west) / step))
rows = int(round((north - south) / step))
grid = np.full((rows, cols), -32768, dtype=np.int16)

for z in sorted(glob.glob(f"{src}/srtm_*.zip")):
    name = z.split("/")[-1][:-4]
    x, y = map(int, name.split("_")[1:3])
    t_west = (x - 1) * 5 - 180.0
    t_north = 60.0 - (y - 1) * 5
    with zipfile.ZipFile(z) as zf:
        data = tifffile.imread(io.BytesIO(zf.read(name + ".tif")))  # 6001x6001, 3" pixels, centre-registered
    n = data.shape[0]
    pix = 5.0 / (n - 1)
    for r in range(rows):
        lat = north - (r + 0.5) * step
        tr = int(round((t_north - lat) / pix))
        if tr < 0 or tr >= n:
            continue
        lons = west + (np.arange(cols) + 0.5) * step
        tc = np.round((lons - t_west) / pix).astype(int)
        ok = (tc >= 0) & (tc < n)
        vals = data[tr, tc[ok]]
        vals = np.where(vals < -1000, -32768, vals)
        grid[r, ok] = vals
    print("packed", name)

with open(dst, "wb") as f:
    f.write(b"MDEM" + struct.pack("<i4d2i", 1, west, south, east, north, cols, rows))
    f.write(grid.astype("<i2").tobytes())
print(f"{cols}x{rows} @ {arcsec}\" -> {dst}, nodata={(grid==-32768).mean():.1%}")
