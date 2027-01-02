# SPDX-License-Identifier: GPL-3.0-only
"""Raymarched 3D aerosol spray paint can for Valen's stage quality & signal path object.

Follows the exact multi-layer architecture of `tools/tv/render_tv.py`:
  can_body.png   premultiplied luminance + alpha of the tintable painted steel body
  can_detail.png untinted brushed tin shoulder, rolled rims, valve cup, ribbed nozzle, gloss
  can_cap_body.png / can_cap_detail.png  snap-on protective overcap (for Protected / DRM)
  can_shadow.png soft contact shadow beneath the can
  can_geometry.json  projected pixel bounds of the cylindrical label band & nozzle orifice

Also writes a visual preview composite when `--preview PATH` is given.
"""
import argparse
import json
import math
import os
import sys
import numpy as np
from PIL import Image, ImageDraw, ImageFont

f32 = np.float32

# ---------------------------------------------------------------- geometry constants
R_BODY = 0.435
Y_BOT = -1.16
Y_SHOULDER = 0.54
Y_DOME_TOP = 0.87
Y_CUP_TOP = 0.965
Y_NOZZLE_BOT = 1.02
Y_NOZZLE_TOP = 1.21
NOZZLE_YAW_DEG = 22.0  # orifice aimed slightly right toward the stage artwork

# Label band on the cylindrical painted body (world Y)
Y_LABEL_TOP = 0.39
Y_LABEL_BOT = -0.94

# ---------------------------------------------------------------- SDF primitives
def length2(x, y):
    return np.sqrt(x * x + y * y + 1e-12)

def length3(x, y, z):
    return np.sqrt(x * x + y * y + z * z + 1e-12)

def sd_cyl_y(px, py, pz, r, y0, y1):
    ym = 0.5 * (y0 + y1)
    hy = 0.5 * (y1 - y0)
    dr = length2(px, pz) - r
    dy = np.abs(py - ym) - hy
    return length2(np.maximum(dr, 0.0), np.maximum(dy, 0.0)) + np.minimum(np.maximum(dr, dy), 0.0)

def sd_torus_y(px, py, pz, R, r, cy):
    q = length2(px, pz) - R
    return length2(q, py - cy) - r

def sd_ellipsoid(px, py, pz, rx, ry, rz):
    k0 = length3(px / rx, py / ry, pz / rz)
    k1 = length3(px / (rx * rx), py / (ry * ry), pz / (rz * rz))
    return k0 * (k0 - 1.0) / np.maximum(k1, 1e-6)

def smin(a, b, k):
    h = np.clip(0.5 + 0.5 * (b - a) / k, 0.0, 1.0)
    return b * (1.0 - h) + a * h - k * h * (1.0 - h)

def rot_y(x, z, deg):
    c = math.cos(math.radians(deg))
    s = math.sin(math.radians(deg))
    return c * x + s * z, -s * x + c * z

# ---------------------------------------------------------------- scene parts
# Materials:
#   1 = painted steel body (tinted at runtime with ValenColors.Primary)
#   2 = brushed spun tinplate (dome shoulder, rolled top/bottom rims)
#   3 = bright crimped chrome/tin (valve cup & crimp ring)
#   4 = matte cream-white plastic (classic ribbed fat-cap actuator nozzle & stem)
#   5 = dark nozzle orifice ring
#   6 = paint-dab inside nozzle orifice (tinted with Primary!)
def parts_open(px, py, pz):
    r_xz = length2(px, pz)

    # 1. Painted cylindrical body (with subtle recessed horizontal grooves near rims)
    body = sd_cyl_y(px, py, pz, R_BODY, Y_BOT + 0.035, Y_SHOULDER - 0.01) - 0.008

    # 2. Rolled steel rims (top & bottom chime) + domed spun-metal shoulder
    bot_rim = sd_torus_y(px, py, pz, R_BODY - 0.002, 0.028, Y_BOT + 0.028)
    bot_foot = sd_cyl_y(px, py, pz, R_BODY - 0.03, Y_BOT + 0.015, Y_BOT + 0.05)
    top_rim = sd_torus_y(px, py, pz, R_BODY + 0.004, 0.025, Y_SHOULDER)

    # Smooth ogive/ellipsoidal dome from Y_SHOULDER to Y_DOME_TOP
    dome_sphere = sd_ellipsoid(px, py - (Y_SHOULDER - 0.02), pz, R_BODY - 0.006, 0.40, R_BODY - 0.006)
    dome = np.maximum(dome_sphere, -(py - Y_SHOULDER + 0.01))
    dome = np.maximum(dome, py - Y_DOME_TOP)
    # Small neck ring where dome meets valve cup
    neck = sd_cyl_y(px, py, pz, 0.205, Y_DOME_TOP - 0.04, Y_DOME_TOP + 0.018) - 0.012
    tin = np.minimum(np.minimum(bot_rim, bot_foot), np.minimum(top_rim, smin(dome, neck, 0.025)))

    # 3. Crimped metallic valve mounting cup
    cup_rim = sd_torus_y(px, py, pz, 0.184, 0.022, Y_CUP_TOP - 0.014)
    cup_wall = sd_cyl_y(px, py, pz, 0.196, Y_DOME_TOP - 0.01, Y_CUP_TOP - 0.014) - 0.006
    cup_well = sd_cyl_y(px, py, pz, 0.138, Y_DOME_TOP + 0.02, Y_CUP_TOP + 0.06)
    cup = np.maximum(np.minimum(cup_rim, cup_wall), -cup_well)
    cup_floor = sd_cyl_y(px, py, pz, 0.152, Y_DOME_TOP + 0.01, Y_DOME_TOP + 0.045)
    chrome = np.minimum(cup, cup_floor)

    # 4. Valve stem + classic ribbed graffiti spray actuator cap
    stem = sd_cyl_y(px, py, pz, 0.046, Y_DOME_TOP + 0.03, Y_NOZZLE_BOT + 0.02)
    ang = np.arctan2(pz, px)
    # Subtle vertical grip fluting around the actuator skirt (24 ribs)
    flute = 0.004 * np.cos(ang * 24.0) * np.clip((py - Y_NOZZLE_BOT) / 0.025, 0.0, 1.0) * np.clip((Y_NOZZLE_TOP - 0.03 - py) / 0.025, 0.0, 1.0)
    # Slight ergonomic slant on top of actuator for finger press
    nx_rot, nz_rot = rot_y(px, pz, -NOZZLE_YAW_DEG)
    slant = -0.016 * (nz_rot / 0.14)
    nozzle_raw = sd_cyl_y(px, py - slant, pz, 0.136 + flute, Y_NOZZLE_BOT, Y_NOZZLE_TOP) - 0.017
    # Concave finger dimple on top of nozzle
    dimple = length3(px, (py - (Y_NOZZLE_TOP + 0.11)) * 1.15, pz) - 0.13
    nozzle = np.maximum(nozzle_raw, -dimple)

    # Recessed circular orifice socket on the front-right face of the nozzle
    oy = 0.5 * (Y_NOZZLE_BOT + Y_NOZZLE_TOP) + 0.006
    orifice_dist = length2(nx_rot, py - oy)
    orifice_cut = np.maximum(orifice_dist - 0.032, -(nz_rot - 0.11))
    nozzle = np.maximum(nozzle, -orifice_cut)
    plastic = np.minimum(stem, nozzle)

    # 5. Dark orifice insert ring
    orifice_ring = np.maximum(orifice_dist - 0.031, np.abs(nz_rot - 0.131) - 0.022)
    orifice_hole = np.maximum(orifice_dist - 0.014, -(nz_rot - 0.133))
    dark_orifice = np.maximum(orifice_ring, -orifice_hole)

    # 6. Tiny fresh-paint dot right inside the orifice center (tinted with Primary)
    paint_dot = length3(nx_rot, py - oy, nz_rot - 0.136) - 0.014

    return [body, tin, chrome, plastic, dark_orifice, paint_dot]

def parts_cap(px, py, pz):
    """Snap-on glossy protective overcap sitting flush over the shoulder rim (Protected/DRM)."""
    t_h = np.clip((py - (Y_SHOULDER + 0.01)) / 0.72, 0.0, 1.0)
    r_cap = (R_BODY - 0.005) - 0.012 * t_h
    cap_main = sd_cyl_y(px, py, pz, r_cap, Y_SHOULDER + 0.015, Y_NOZZLE_TOP + 0.025) - 0.032
    top_recess = sd_cyl_y(px, py, pz, R_BODY - 0.08, Y_NOZZLE_TOP + 0.042, Y_NOZZLE_TOP + 0.11) - 0.01
    cap = np.maximum(cap_main, -top_recess)
    cap = np.maximum(cap, -(py - (Y_SHOULDER + 0.005)))
    return [cap]

def scene_eval(parts_fn, px, py, pz):
    ds = parts_fn(px, py, pz)
    out = ds[0]
    for x in ds[1:]:
        out = np.minimum(out, x)
    return out

def mat_eval(parts_fn, px, py, pz):
    ds = np.stack(parts_fn(px, py, pz))
    return np.argmin(ds, axis=0) + 1

# ---------------------------------------------------------------- camera
CAM_DIST = 6.8
CAM_Y = 0.54
LOOK_Y = 0.02
HALF_H = 1.44

def camera():
    eye = np.array([0.0, CAM_Y, CAM_DIST], f32)
    target = np.array([0.0, LOOK_Y, 0.0], f32)
    fwd = target - eye
    fwd /= np.linalg.norm(fwd)
    right = np.cross(fwd, [0.0, 1.0, 0.0]).astype(f32)
    right /= np.linalg.norm(right)
    up = np.cross(right, fwd).astype(f32)
    focal = np.linalg.norm(target - eye) / HALF_H
    return eye, fwd, right, up, focal

def project(point, w, h):
    eye, fwd, right, up, focal = camera()
    p = np.array(point, f32) - eye
    cz = float(p @ fwd)
    u = float(p @ right) / cz * focal
    v = float(p @ up) / cz * focal
    aspect = w / h
    x_px = (u / aspect + 1.0) * 0.5 * w
    y_px = (1.0 - (v + 1.0) * 0.5) * h
    return x_px, y_px

# ---------------------------------------------------------------- studio lighting
KEY = np.array([-0.58, 0.68, 0.52], f32); KEY /= np.linalg.norm(KEY)
FILL = np.array([0.78, 0.12, 0.48], f32); FILL /= np.linalg.norm(FILL)
RIM = np.array([0.38, 0.42, -0.82], f32); RIM /= np.linalg.norm(RIM)

def studio_env(dx, dy, dz):
    # Tall vertical studio softbox on front-left (creates the iconic crisp vertical highlight on cylindrical cans!)
    softbox_left = np.exp(-((dx + 0.52) ** 2 * 26.0 + (dy - 0.18) ** 2 * 1.4 + (dz - 0.72) ** 2 * 6.0)) * 2.55
    # Narrow cool rim strip on right edge (separates dark cylinder cleanly from Valen's dark wall!)
    rim_right = np.exp(-((dx - 0.84) ** 2 * 28.0 + (dy - 0.10) ** 2 * 1.8)) * 1.35
    # Soft overhead bounce for the spun-tin dome
    overhead = np.exp(-((dx + 0.10) ** 2 * 4.0 + (dy - 0.92) ** 2 * 8.0)) * 1.15
    ambient = 0.16 + 0.34 * np.clip((dy + 0.4) / 1.2, 0.0, 1.0) ** 1.4
    return ambient + softbox_left + rim_right + overhead

def render_pass(w_out, h_out, ss, parts_fn, is_cap=False):
    w, h = w_out * ss, h_out * ss
    eye, fwd, right, up, focal = camera()
    js, is_ = np.meshgrid(np.arange(h, dtype=f32), np.arange(w, dtype=f32), indexing='ij')
    u = ((is_ + 0.5) / w * 2.0 - 1.0) * (w / h)
    v = 1.0 - (js + 0.5) / h * 2.0
    dx = fwd[0] * focal + right[0] * u + up[0] * v
    dy = fwd[1] * focal + right[1] * u + up[1] * v
    dz = fwd[2] * focal + right[2] * u + up[2] * v
    n = np.sqrt(dx * dx + dy * dy + dz * dz)
    dx /= n; dy /= n; dz /= n

    ox = np.full_like(dx, eye[0])
    oy = np.full_like(dx, eye[1])
    oz = np.full_like(dx, eye[2])

    t = np.full(dx.shape, 4.2, f32)
    alive = np.ones(dx.shape, bool)
    hit = np.zeros(dx.shape, bool)
    for _ in range(130):
        idx = np.nonzero(alive)
        if idx[0].size == 0:
            break
        px = ox[idx] + dx[idx] * t[idx]
        py = oy[idx] + dy[idx] * t[idx]
        pz = oz[idx] + dz[idx] * t[idx]
        d = scene_eval(parts_fn, px, py, pz)
        t[idx] += d * 0.88
        done = d < 0.0012
        far = t[idx] > 9.5
        hit[idx[0][done], idx[1][done]] = True
        stop = done | far
        alive[idx[0][stop], idx[1][stop]] = False

    body = np.zeros((h, w, 2), f32)    # premul luminance, alpha
    detail = np.zeros((h, w, 4), f32)  # premul rgb, alpha

    hi = np.nonzero(hit)
    if hi[0].size > 0:
        px = ox[hi] + dx[hi] * t[hi]
        py = oy[hi] + dy[hi] * t[hi]
        pz = oz[hi] + dz[hi] * t[hi]
        rdx, rdy, rdz = dx[hi], dy[hi], dz[hi]

        e = 0.0012
        tetra = [(1, -1, -1), (-1, -1, 1), (-1, 1, -1), (1, 1, 1)]
        nx = ny = nz = 0.0
        for a, b, c in tetra:
            s = scene_eval(parts_fn, px + a * e, py + b * e, pz + c * e)
            nx = nx + a * s
            ny = ny + b * s
            nz = nz + c * s
        nl = np.sqrt(nx * nx + ny * ny + nz * nz) + 1e-9
        nx /= nl; ny /= nl; nz /= nl

        mat = mat_eval(parts_fn, px, py, pz)

        # Ambient occlusion
        ao = np.zeros_like(px)
        for i, hh in enumerate([0.015, 0.045, 0.095, 0.16, 0.25]):
            ao += (hh - scene_eval(parts_fn, px + nx * hh, py + ny * hh, pz + nz * hh)) * (0.76 ** i)
        ao = np.clip(1.0 - 2.4 * ao, 0.0, 1.0)

        # Soft shadow toward key light
        sh = np.ones_like(px)
        st = np.full_like(px, 0.018)
        sx, sy, sz = px + nx * 0.003, py + ny * 0.003, pz + nz * 0.003
        for _ in range(36):
            d = scene_eval(parts_fn, sx + KEY[0] * st, sy + KEY[1] * st, sz + KEY[2] * st)
            sh = np.minimum(sh, np.clip(10.0 * d / st, 0.0, 1.0))
            st += np.clip(d, 0.008, 0.12)
        sh = np.clip(sh, 0.0, 1.0)

        vx, vy, vz = -rdx, -rdy, -rdz
        ndv = np.clip(nx * vx + ny * vy + nz * vz, 0.0, 1.0)

        def lam(L):
            return np.clip(nx * L[0] + ny * L[1] + nz * L[2], 0.0, 1.0)

        def spec(L, power):
            hx, hy, hz = L[0] + vx, L[1] + vy, L[2] + vz
            hn = np.sqrt(hx * hx + hy * hy + hz * hz) + 1e-9
            return np.clip((nx * hx + ny * hy + nz * hz) / hn, 0.0, 1.0) ** power

        rx = rdx - 2.0 * (rdx * nx + rdy * ny + rdz * nz) * nx
        ry = rdy - 2.0 * (rdx * nx + rdy * ny + rdz * nz) * ny
        rz = rdz - 2.0 * (rdx * nx + rdy * ny + rdz * nz) * nz
        envr = studio_env(rx, ry, rz)
        fres = 0.04 + 0.96 * (1.0 - ndv) ** 5

        diffuse = 0.24 * ao + 0.88 * lam(KEY) * sh + 0.28 * lam(FILL) * (0.45 + 0.55 * ao) + 0.34 * lam(RIM)
        enamel_gloss = (
            0.90 * spec(KEY, 95) * sh
            + 0.22 * spec(FILL, 48)
            + 0.36 * spec(RIM, 40)
            + fres * envr * 0.52 * (0.35 + 0.65 * ao)
        )

        lum = np.zeros_like(px)
        drgb = np.zeros((px.size, 3), f32)
        da = np.zeros_like(px)

        if is_cap:
            # Glossy snap-on overcap (tinted body + crisp clearcoat gloss)
            lum[:] = np.clip(diffuse * 0.94, 0.0, 1.0)
            ga = np.clip(enamel_gloss * 1.15, 0.0, 1.0)
            drgb[:] = ga[:, None]
            da[:] = ga
            body[hi[0], hi[1], 0] = lum
            body[hi[0], hi[1], 1] = 1.0
        else:
            # 1: Painted enamel steel body (tinted at runtime)
            m = mat == 1
            lum[m] = np.clip(diffuse[m] * 0.96, 0.0, 1.0)
            ga = np.clip(enamel_gloss[m] * 0.88, 0.0, 1.0)
            drgb[m] = ga[:, None]
            da[m] = ga

            # 2: Spun brushed tinplate (domed shoulder & rolled steel rims)
            m = mat == 2
            # Ultra-fine satin spun micro-grooves along vertical height
            spun = 1.0 + 0.022 * np.sin(py[m] * 420.0)
            tin_val = (0.14 + 0.62 * envr[m] * (0.42 + 0.58 * ao[m]) + 0.65 * spec(KEY, 70)[m] * sh[m] + 0.24 * diffuse[m]) * spun
            drgb[m] = np.clip(tin_val, 0.0, 1.0)[:, None] * np.array([0.84, 0.86, 0.90], f32)
            da[m] = 1.0

            # 3: Brighter chrome/tin valve cup
            m = mat == 3
            chr_val = 0.12 + 0.84 * envr[m] * (0.45 + 0.55 * ao[m]) + 0.85 * spec(KEY, 130)[m] * sh[m]
            drgb[m] = np.clip(chr_val, 0.0, 1.0)[:, None] * np.array([0.92, 0.94, 0.98], f32)
            da[m] = 1.0

            # 4: Matte cream-white actuator nozzle & stem
            m = mat == 4
            noz_val = 0.88 * diffuse[m] + 0.28 * enamel_gloss[m]
            drgb[m] = np.clip(noz_val[:, None] * np.array([0.97, 0.95, 0.92], f32), 0.0, 1.0)
            da[m] = 1.0

            # 5: Dark nozzle orifice insert
            m = mat == 5
            dark_val = 0.07 * diffuse[m] + 0.18 * enamel_gloss[m]
            drgb[m] = np.clip(dark_val, 0.0, 1.0)[:, None]
            da[m] = 1.0

            # 6: Fresh paint dot inside orifice (tinted with Primary!)
            m = mat == 6
            lum[m] = np.clip(0.55 + 0.45 * diffuse[m], 0.0, 1.0)
            drgb[m] = 0.12
            da[m] = 0.12

            body[hi[0], hi[1], 0] = lum
            body[hi[0], hi[1], 1] = np.where((mat == 1) | (mat == 6), 1.0, 0.0)

        detail[hi[0], hi[1], :3] = drgb
        detail[hi[0], hi[1], 3] = da

    def down(img):
        return img.reshape(h_out, ss, w_out, ss, img.shape[2]).mean(axis=(1, 3))

    return down(body), down(detail)

def render_shadow(w_out, h_out):
    """Soft ambient contact shadow anchored under the can's base chime."""
    cx, cy = project((0.0, Y_BOT, 0.0), w_out, h_out)
    rx = abs(project((R_BODY, Y_BOT, 0.0), w_out, h_out)[0] - cx) * 1.18
    ry = rx * 0.26
    js, is_ = np.meshgrid(np.arange(h_out, dtype=f32), np.arange(w_out, dtype=f32), indexing='ij')
    d = np.sqrt(((is_ - cx) / rx) ** 2 + ((js - cy) / ry) ** 2)
    alpha = np.clip(np.exp(-d * d * 2.2) * 0.65, 0.0, 1.0)
    rgba = np.zeros((h_out, w_out, 4), np.uint8)
    rgba[:, :, 3] = np.round(alpha * 255).astype(np.uint8)
    return Image.fromarray(rgba, "RGBA")

def save_body(body, path):
    a = np.clip(body[:, :, 1], 0.0, 1.0)
    lum = np.where(a > 1e-4, np.clip(body[:, :, 0] / np.maximum(a, 1e-4), 0.0, 1.0), 0.0)
    rgba = np.zeros((body.shape[0], body.shape[1], 4), np.uint8)
    v = np.round(lum * 255).astype(np.uint8)
    rgba[:, :, 0] = v
    rgba[:, :, 1] = v
    rgba[:, :, 2] = v
    rgba[:, :, 3] = np.round(a * 255).astype(np.uint8)
    Image.fromarray(rgba, "RGBA").save(path)

def save_detail(detail, path):
    a = np.clip(detail[:, :, 3], 0.0, 1.0)
    rgb = np.where(a[:, :, None] > 1e-4, np.clip(detail[:, :, :3] / np.maximum(a[:, :, None], 1e-4), 0.0, 1.0), 0.0)
    rgba = np.zeros((detail.shape[0], detail.shape[1], 4), np.uint8)
    rgba[:, :, :3] = np.round(rgb * 255).astype(np.uint8)
    rgba[:, :, 3] = np.round(a * 255).astype(np.uint8)
    Image.fromarray(rgba, "RGBA").save(path)

def tint_composite(body, detail, hex_color, cap_body=None, cap_detail=None, label_info=None):
    """Composite body (tinted), optional wrapped paper label, detail gloss, and optional cap."""
    r = int(hex_color[1:3], 16) / 255.0
    g = int(hex_color[3:5], 16) / 255.0
    b = int(hex_color[5:7], 16) / 255.0
    h, w = body.shape[:2]
    out = np.zeros((h, w, 4), f32)

    # Premul body tinted by primary
    ba = np.clip(body[:, :, 1], 0.0, 1.0)
    bl = np.clip(body[:, :, 0], 0.0, 1.0)
    out[:, :, 0] = bl * r
    out[:, :, 1] = bl * g
    out[:, :, 2] = bl * b
    out[:, :, 3] = ba

    # Optional cylindrical paper label preview (wrapped with true elliptical arc & body shading!)
    if label_info is not None:
        lx0, lx1, ly0_center, ly1_center, ly0_edge, ly1_edge, codec, rate, kbps, verdict = label_info
        lw = int(round((lx1 - lx0) * 1.55))
        lh = int(round(ly1_center - ly0_center))
        lbl = Image.new("RGBA", (lw, lh), (28, 27, 32, 255))
        dr = ImageDraw.Draw(lbl)
        # Subtle top/bottom label paper trim
        dr.rectangle([0, 0, lw, 2], fill=(255, 255, 255, 34))
        dr.rectangle([0, lh - 2, lw, lh], fill=(255, 255, 255, 26))
        # Printed content cleanly centered in the front viewing window (u = 0.27 .. 0.74)
        x_in = int(lw * 0.275)
        x_end = int(lw * 0.735)
        sw = int(lw * 0.12)
        dr.rounded_rectangle([x_in, int(lh * 0.10), x_in + sw, int(lh * 0.155)], radius=4, fill=(int(r * 255), int(g * 255), int(b * 255), 255))
        font_dir = "/home/dodo986/Projects/valen/ui/src/commonMain/composeResources/font"
        try:
            f_big = ImageFont.truetype(os.path.join(font_dir, "inter_semibold.ttf"), max(15, int(lh * 0.165)))
            f_mid = ImageFont.truetype(os.path.join(font_dir, "inter_medium.ttf"), max(10, int(lh * 0.072)))
            f_sm = ImageFont.truetype(os.path.join(font_dir, "inter_semibold.ttf"), max(10, int(lh * 0.074)))
            f_tiny = ImageFont.truetype(os.path.join(font_dir, "bricolage_semibold.ttf"), max(8, int(lh * 0.054)))
        except Exception:
            f_big = f_mid = f_sm = f_tiny = ImageFont.load_default()
        dr.text((x_in, int(lh * 0.21)), codec, fill=(255, 255, 255, 245), font=f_big)
        dr.text((x_in, int(lh * 0.43)), rate, fill=(255, 255, 255, 178), font=f_mid)
        dr.text((x_in, int(lh * 0.54)), kbps, fill=(255, 255, 255, 145), font=f_mid)
        dr.line([(x_in, int(lh * 0.67)), (x_end, int(lh * 0.67))], fill=(255, 255, 255, 34), width=1)
        dr.text((x_in, int(lh * 0.72)), verdict, fill=(int(r * 255), int(g * 255), int(b * 255), 240), font=f_sm)
        dr.text((x_in, int(lh * 0.86)), "valen", fill=(255, 255, 255, 72), font=f_tiny)

        lbl_np = np.asarray(lbl, dtype=f32) / 255.0
        cx = 0.5 * (lx0 + lx1)
        rad = 0.5 * (lx1 - lx0)
        sag_top = ly0_center - ly0_edge
        sag_bot = ly1_center - ly1_edge
        for x in range(max(0, int(math.floor(lx0))), min(w, int(math.ceil(lx1)))):
            nx_cyl = (x - cx) / max(rad, 1e-4)
            if abs(nx_cyl) > 0.996:
                continue
            cz_cyl = math.sqrt(max(0.0, 1.0 - nx_cyl * nx_cyl))
            y_top_x = ly0_edge + sag_top * cz_cyl
            y_bot_x = ly1_edge + sag_bot * cz_cyl
            y0i = max(0, int(round(y_top_x)))
            y1i = min(h, int(round(y_bot_x)))
            if y1i <= y0i:
                continue
            theta = math.asin(nx_cyl)  # -pi/2 .. +pi/2
            u_norm = 0.5 + (theta / (math.pi * 0.82)) * 0.5
            if 0.0 <= u_norm < 1.0:
                sx = min(lw - 1, max(0, int(u_norm * lw)))
                ys = np.arange(y0i, y1i)
                v_norm = (ys - y_top_x) / max(y_bot_x - y_top_x, 1e-4)
                sy = np.clip((v_norm * (lh - 1)).astype(np.int32), 0, lh - 1)
                mask = ba[ys, x]
                shade = np.clip(bl[ys, x] / np.maximum(mask, 1e-4) * 1.10, 0.16, 1.08)
                src = lbl_np[sy, sx, :3] * shade[:, None]
                out[ys, x, :3] = out[ys, x, :3] * (1.0 - mask[:, None]) + src * mask[:, None]

    # Over-composite detail (premul)
    da = np.clip(detail[:, :, 3], 0.0, 1.0)
    out[:, :, :3] = detail[:, :, :3] + out[:, :, :3] * (1.0 - da[:, :, None])
    out[:, :, 3] = da + out[:, :, 3] * (1.0 - da)

    if cap_body is not None and cap_detail is not None:
        ca = np.clip(cap_body[:, :, 1], 0.0, 1.0)
        cl = np.clip(cap_body[:, :, 0], 0.0, 1.0)
        crgb = np.stack([cl * r, cl * g, cl * b], axis=-1)
        out[:, :, :3] = crgb + out[:, :, :3] * (1.0 - ca[:, :, None])
        out[:, :, 3] = ca + out[:, :, 3] * (1.0 - ca)
        cda = np.clip(cap_detail[:, :, 3], 0.0, 1.0)
        out[:, :, :3] = cap_detail[:, :, :3] + out[:, :, :3] * (1.0 - cda[:, :, None])
        out[:, :, 3] = cda + out[:, :, 3] * (1.0 - cda)

    a = np.clip(out[:, :, 3], 0.0, 1.0)
    rgb = np.where(a[:, :, None] > 1e-4, np.clip(out[:, :, :3] / np.maximum(a[:, :, None], 1e-4), 0.0, 1.0), 0.0)
    rgba = np.zeros((h, w, 4), np.uint8)
    rgba[:, :, :3] = np.round(rgb * 255).astype(np.uint8)
    rgba[:, :, 3] = np.round(a * 255).astype(np.uint8)
    return Image.fromarray(rgba, "RGBA")

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out_dir")
    ap.add_argument("--width", type=int, default=220)
    ap.add_argument("--height", type=int, default=420)
    ap.add_argument("--ss", type=int, default=2)
    ap.add_argument("--preview", type=str, default=None)
    args = ap.parse_args()

    os.makedirs(args.out_dir, exist_ok=True)
    W, H, SS = args.width, args.height, args.ss

    print(f"Rendering open aerosol can ({W}x{H}, SS={SS})...")
    body, detail = render_pass(W, H, SS, parts_open, is_cap=False)
    print(f"Rendering snap-on cap ({W}x{H}, SS={SS})...")
    cap_body, cap_detail = render_pass(W, H, SS, parts_cap, is_cap=True)
    shadow = render_shadow(W, H)

    save_body(body, os.path.join(args.out_dir, "can_body.png"))
    save_detail(detail, os.path.join(args.out_dir, "can_detail.png"))
    save_body(cap_body, os.path.join(args.out_dir, "can_cap_body.png"))
    save_detail(cap_detail, os.path.join(args.out_dir, "can_cap_detail.png"))
    shadow.save(os.path.join(args.out_dir, "can_shadow.png"))

    cx, ly_top = project((0.0, Y_LABEL_TOP, R_BODY), W, H)
    _, ly_bot = project((0.0, Y_LABEL_BOT, R_BODY), W, H)
    _, ly_top_edge = project((R_BODY, Y_LABEL_TOP, 0.0), W, H)
    _, ly_bot_edge = project((R_BODY, Y_LABEL_BOT, 0.0), W, H)
    lx_left, _ = project((-R_BODY, 0.5 * (Y_LABEL_TOP + Y_LABEL_BOT), 0.0), W, H)
    lx_right, _ = project((R_BODY, 0.5 * (Y_LABEL_TOP + Y_LABEL_BOT), 0.0), W, H)
    # Nozzle orifice tip in world coords
    rad_yaw = math.radians(NOZZLE_YAW_DEG)
    ntx, nty = project((math.sin(rad_yaw) * 0.138, 0.5 * (Y_NOZZLE_BOT + Y_NOZZLE_TOP) + 0.006, math.cos(rad_yaw) * 0.138), W, H)

    geom = {
        "width": int(W),
        "height": int(H),
        "centerX": round(float(cx) / W, 5),
        "radiusX": round(0.5 * float(lx_right - lx_left) / W, 5),
        "labelTop": round(float(ly_top) / H, 5),
        "labelBottom": round(float(ly_bot) / H, 5),
        "labelTopEdge": round(float(ly_top_edge) / H, 5),
        "labelBottomEdge": round(float(ly_bot_edge) / H, 5),
        "nozzleX": round(float(ntx) / W, 5),
        "nozzleY": round(float(nty) / H, 5),
    }
    with open(os.path.join(args.out_dir, "can_geometry.json"), "w") as f:
        json.dump(geom, f, indent=2)
    print("Geometry:", geom)

    if args.preview:
        # Build a dark obsidian studio review board with 4 variants:
        # 1) Default Valen Pink (#E84C8B) FLAC 24-bit
        # 2) Cover Amber (#E69F4E) OPUS Shaped
        # 3) Cover Teal (#5AC4B2) AAC Live
        # 4) Capped Protected (#E84C8B) Spotify DRM
        board_w, board_h = W * 4 + 140, H + 110
        board = Image.new("RGBA", (board_w, board_h), (12, 12, 14, 255))
        # Subtle Valen concrete grain
        rng = np.random.default_rng(7)
        noise = rng.integers(-6, 7, size=(board_h, board_w, 1), dtype=np.int16)
        b_np = np.clip(np.asarray(board, dtype=np.int16) + np.concatenate([noise, noise, noise, np.zeros_like(noise)], axis=2), 0, 255).astype(np.uint8)
        board = Image.fromarray(b_np, "RGBA")

        variants = [
            ("#E84C8B", False, ("FLAC", "96 kHz · 24-bit", "lossless", "Bit-perfect")),
            ("#E29A52", False, ("OPUS", "48 kHz · 32-bit", "160 kbps", "Shaped")),
            ("#5AC4B2", False, ("AAC", "44.1 kHz", "128 kbps", "Live")),
            ("#E84C8B", True, ("AAC", "44.1 kHz", "Web Player", "Protected")),
        ]
        for idx, (col, capped, lbl) in enumerate(variants):
            ox = 35 + idx * (W + 24)
            oy = 45
            board.alpha_composite(shadow, (ox, oy + 12))
            img = tint_composite(
                body,
                detail,
                col,
                cap_body=cap_body if capped else None,
                cap_detail=cap_detail if capped else None,
                label_info=(lx_left, lx_right, ly_top, ly_bot, ly_top_edge, ly_bot_edge, *lbl),
            )
            board.alpha_composite(img, (ox, oy))
        os.makedirs(os.path.dirname(args.preview), exist_ok=True)
        board.convert("RGB").save(args.preview)
        print("Saved preview:", args.preview)

if __name__ == "__main__":
    main()
