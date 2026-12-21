#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Build Valen's production Room CRT Now Playing WebP assets and geometry metadata.

Inputs (under SCRATCH dir):
    scene_master.png   Nano Banana 1344x756 clean-plate CRT on dark desk with curtains
    room_only.png      Aligned 1344x756 room backdrop with TV removed
    vhs_case.png       Blender 5.3.1 RGBA hollow cardboard VHS slipcase
    vhs_shadow.png     Blender 5.3.1 RGBA curved TV-crown contact shadow
    vhs_meta.json      Blender projected front spine quad

Outputs (written into Valen repo):
    ui/src/commonMain/composeResources/drawable/room_bg.webp
    ui/src/commonMain/composeResources/drawable/room_tv_shell.webp
    ui/src/commonMain/composeResources/drawable/room_tv_glass.webp
    ui/src/commonMain/composeResources/drawable/room_vhs_case.webp
    ui/src/commonMain/composeResources/drawable/room_vhs_shadow.webp
    tools/room/room_geometry.json
"""
import json
import math
import os
import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

REPO = "/home/dodo986/Projects/valen"
SCRATCH = "/home/dodo986/.gemini/antigravity/brain/9051e176-fc91-4cdf-8f2a-8060c19dc7f7/scratch/crt_scene"
DRAWABLE_DIR = os.path.join(REPO, "ui/src/commonMain/composeResources/drawable")
GEOM_OUT = os.path.join(REPO, "tools/room/room_geometry.json")
VERIFY_OUT = os.path.join(SCRATCH, "verify_assets.png")

FONT_SEMI = os.path.join(REPO, "ui/src/commonMain/composeResources/font/inter_semibold.ttf")
FONT_MED = os.path.join(REPO, "ui/src/commonMain/composeResources/font/inter_medium.ttf")
FONT_DISPLAY = os.path.join(REPO, "ui/src/commonMain/composeResources/font/bricolage_semibold.ttf")

# Exact screen inner glass opening corners in scene_master.png (normalized 0..1)
SCREEN_QUAD_N = [
    [0.517, 0.312],  # TL
    [0.752, 0.324],  # TR
    [0.754, 0.654],  # BR
    [0.519, 0.673],  # BL
]
BOW_TOP = 0.034
BOW_BOT = 0.018
BOW_SIDE = 0.010


def curved_screen_polygon(w, h, quad_n=SCREEN_QUAD_N, bow_top=BOW_TOP, bow_bot=BOW_BOT, bow_side=BOW_SIDE):
    tl, tr, br, bl = [np.array([p[0] * w, p[1] * h], dtype=np.float32) for p in quad_n]
    center = (tl + tr + br + bl) * 0.25
    sw = float(np.linalg.norm(tr - tl))
    sh = float(np.linalg.norm(bl - tl))
    pts = []
    n = 32

    def norm(v):
        l = np.linalg.norm(v)
        return v / l if l > 1e-6 else v

    def push_edge(p0, p1, bow, out_vec):
        for i in range(n):
            t = i / float(n)
            p = p0 * (1.0 - t) + p1 * t
            b = 4.0 * t * (1.0 - t) * bow
            pts.append((float(p[0] + out_vec[0] * b), float(p[1] + out_vec[1] * b)))

    push_edge(tl, tr, sh * bow_top, norm((tl + tr) * 0.5 - center))
    push_edge(tr, br, sw * bow_side, norm((tr + br) * 0.5 - center))
    push_edge(br, bl, sh * bow_bot, norm((br + bl) * 0.5 - center))
    push_edge(bl, tl, sw * bow_side, norm((bl + tl) * 0.5 - center))
    return pts


def build_screen_mask(w, h):
    pts = curved_screen_polygon(w, h)
    mask = Image.new("L", (w, h), 0)
    ImageDraw.Draw(mask).polygon(pts, fill=255)
    return mask.filter(ImageFilter.GaussianBlur(radius=0.9))


def grade_nocturnal_room(rgb_arr):
    """Deep midnight bedroom grade: preserves fabric weave, wood grain, and cool moonlight seam."""
    x = np.clip(rgb_arr.astype(np.float32) / 255.0, 0.0, 1.0)
    h, w, _ = x.shape
    # Decode to approx linear
    lin = np.power(x, 2.2)

    # Strong exposure pull so the room truly reads as a dark night bedroom
    # Keep a subtle cool moonlight kiss along the curtain seam (x ~ 0.17..0.22)
    xx = np.linspace(0, 1, w, dtype=np.float32)[None, :]
    yy = np.linspace(0, 1, h, dtype=np.float32)[:, None]
    seam = np.exp(-((xx - 0.195) / 0.048) ** 2) * (1.0 - np.clip((yy - 0.80) / 0.16, 0.0, 1.0))

    exposure = 0.31 + 0.30 * seam
    lin = lin * exposure[:, :, None]

    # Cool midnight shift in deep shadows & moonlight seam
    cool_tint = np.array([0.90, 0.94, 1.06], dtype=np.float32)
    lin = lin * (0.94 + 0.06 * cool_tint)[None, None, :]
    lin[:, :, 2] += seam * 0.0028

    # Gentle soft filmic shoulder & re-encode
    out = np.power(np.clip(lin, 0.0, 1.0), 1.0 / 2.2)
    # Soft outer edge vignette melting into #050507
    vx = np.clip(np.abs(xx - 0.54) / 0.62, 0.0, 1.0)
    vy = np.clip(np.abs(yy - 0.48) / 0.68, 0.0, 1.0)
    vig = 1.0 - 0.62 * np.power(np.clip(vx * vx * 0.85 + vy * vy * 0.65, 0.0, 1.0), 1.35)
    # Extra subtle top fade for clean blending into tall portrait phones
    top_fade = 0.72 + 0.28 * np.clip(yy / 0.16, 0.0, 1.0)
    vig = vig * top_fade

    floor = np.array([5.0 / 255.0, 5.0 / 255.0, 7.0 / 255.0], dtype=np.float32)
    out = floor[None, None, :] + (out - floor[None, None, :]) * vig[:, :, None]
    return np.clip(out * 255.0, 0.0, 255.0).astype(np.uint8)


def grade_nocturnal_tv(rgb_arr):
    """Dark moody silver TV cabinet: dimmer overall, keeping satin metallic rim catchlights."""
    x = np.clip(rgb_arr.astype(np.float32) / 255.0, 0.0, 1.0)
    lin = np.power(x, 2.2)
    # Slight metallic contrast so the silver bevel reads unmistakably as brushed aluminum/silver in the dark
    lin = np.power(lin * 0.35, 0.96)
    # Very gentle cool moonlight tint
    lin *= np.array([0.96, 0.97, 1.03], dtype=np.float32)[None, None, :]
    out = np.power(np.clip(lin, 0.0, 1.0), 1.0 / 2.2)
    return np.clip(out * 255.0, 0.0, 255.0).astype(np.uint8)


def grade_nocturnal_vhs(rgba_arr):
    """Grade Blender 3D VHS slipcase to match dark midnight room + faint 35mm grain."""
    rgb = np.clip(rgba_arr[:, :, :3].astype(np.float32) / 255.0, 0.0, 1.0)
    alpha = rgba_arr[:, :, 3:4].astype(np.float32)
    lin = np.power(rgb, 2.2) * 0.46
    lin *= np.array([0.96, 0.96, 1.02], dtype=np.float32)[None, None, :]
    out = np.power(np.clip(lin, 0.0, 1.0), 1.0 / 2.2)
    rng = np.random.default_rng(7)
    grain = rng.normal(0.0, 0.008, out.shape).astype(np.float32)
    out = np.clip((out + grain) * 255.0, 0.0, 255.0)
    return np.concatenate([out, alpha], axis=2).astype(np.uint8)


def extract_tv_alpha(master_rgb, room_rgb):
    """Build clean TV foreground alpha from aligned (master - room) difference inside TV bbox."""
    h, w, _ = master_rgb.shape
    diff = np.abs(master_rgb.astype(np.float32) - room_rgb.astype(np.float32)).max(axis=2)

    # Restrict strictly to TV cabinet silhouette (exclude surrounding desk shadow bleed)
    roi = np.zeros((h, w), dtype=np.uint8)
    roi[int(0.24 * h):int(0.892 * h), int(0.402 * w):int(0.785 * w)] = 1
    # Trim only the desk-level rectangle directly below the curved rear hump (keep real plastic!)
    roi[int(0.842 * h):int(0.90 * h), int(0.400 * w):int(0.448 * w)] = 0

    # Threshold difference cleanly so dark brown wood grain around the feet is never kept
    fg = ((diff > 11.0) & (roi == 1)).astype(np.uint8) * 255
    mask_img = Image.fromarray(fg, "L")
    # Morphological close via MaxFilter then MinFilter to seal dark interior patches
    mask_img = mask_img.filter(ImageFilter.MaxFilter(5)).filter(ImageFilter.MinFilter(5))
    # Fill strictly the solid CRT interior polygon so the whole dark body is guaranteed opaque
    draw = ImageDraw.Draw(mask_img)
    inner_poly = [
        (int(0.455 * w), int(0.265 * h)),
        (int(0.755 * w), int(0.275 * h)),
        (int(0.768 * w), int(0.680 * h)),
        (int(0.752 * w), int(0.840 * h)),
        (int(0.515 * w), int(0.875 * h)),
        (int(0.460 * w), int(0.855 * h)),
        (int(0.415 * w), int(0.620 * h)),
        (int(0.418 * w), int(0.410 * h)),
    ]
    draw.polygon(inner_poly, fill=255)
    # Soft feather along the very bottom edge to blend invisibly into the animated desk
    arr = np.asarray(mask_img.filter(ImageFilter.GaussianBlur(radius=1.0)), dtype=np.float32) * roi.astype(np.float32)
    yy = np.linspace(0, 1, h, dtype=np.float32)[:, None]
    foot_taper = np.clip((0.892 - yy) / 0.025, 0.0, 1.0)
    arr *= foot_taper
    return np.clip(arr, 0, 255).astype(np.uint8)


def crop_to_alpha(rgba_img, pad=4):
    arr = np.asarray(rgba_img)
    ys, xs = np.where(arr[:, :, 3] > 6)
    if len(xs) == 0:
        return rgba_img, (0, 0, rgba_img.width, rgba_img.height)
    x0 = max(0, int(xs.min()) - pad)
    y0 = max(0, int(ys.min()) - pad)
    x1 = min(rgba_img.width, int(xs.max()) + pad + 1)
    y1 = min(rgba_img.height, int(ys.max()) + pad + 1)
    return rgba_img.crop((x0, y0, x1, y1)), (x0, y0, x1, y1)


def find_perspective_coeffs(src_pts, dst_pts):
    matrix = []
    for (x, y), (u, v) in zip(dst_pts, src_pts):
        matrix.append([x, y, 1, 0, 0, 0, -u * x, -u * y])
        matrix.append([0, 0, 0, x, y, 1, -v * x, -v * y])
    return np.linalg.solve(np.array(matrix, dtype=np.float64), np.array([c for p in src_pts for c in p], dtype=np.float64)).tolist()


def main():
    os.makedirs(DRAWABLE_DIR, exist_ok=True)
    master_img = Image.open(os.path.join(SCRATCH, "scene_master.png")).convert("RGB")
    room_img = Image.open(os.path.join(SCRATCH, "room_only.png")).convert("RGB")
    vhs_case_img = Image.open(os.path.join(SCRATCH, "vhs_case.png")).convert("RGBA")
    vhs_shadow_img = Image.open(os.path.join(SCRATCH, "vhs_shadow.png")).convert("RGBA")
    with open(os.path.join(SCRATCH, "vhs_meta.json")) as f:
        vhs_meta = json.load(f)

    w, h = master_img.size
    master_rgb = np.asarray(master_img)
    room_rgb = np.asarray(room_img)

    # 1. Room Backdrop (dark midnight grade)
    room_graded = Image.fromarray(grade_nocturnal_room(room_rgb), "RGB")
    bg_path = os.path.join(DRAWABLE_DIR, "room_bg.webp")
    room_graded.save(bg_path, "WEBP", quality=86, method=6)

    # 2. TV Shell Cutout (curved glass opening punched out to alpha = 0)
    tv_alpha = extract_tv_alpha(master_rgb, room_rgb)
    screen_mask = np.asarray(build_screen_mask(w, h), dtype=np.uint8)
    shell_alpha = np.clip(tv_alpha.astype(np.float32) * (1.0 - screen_mask.astype(np.float32) / 255.0), 0, 255).astype(np.uint8)
    tv_graded = grade_nocturnal_tv(master_rgb)
    shell_rgba = Image.fromarray(np.dstack([tv_graded, shell_alpha]), "RGBA")
    shell_cropped, (sx0, sy0, sx1, sy1) = crop_to_alpha(shell_rgba, pad=2)
    shell_path = os.path.join(DRAWABLE_DIR, "room_tv_shell.webp")
    shell_cropped.save(shell_path, "WEBP", quality=88, method=6)

    # 3. Curved Glass Specular Reflection Overlay (subtle room reflection + inner bezel shadow)
    glass_arr = np.zeros((h, w, 4), dtype=np.float32)
    # Extract faint cool highlight from original smoked glass inside screen opening
    orig_luma = (0.299 * master_rgb[:, :, 0] + 0.587 * master_rgb[:, :, 1] + 0.114 * master_rgb[:, :, 2]) / 255.0
    # Subtle soft sheen peaking gently toward the left curtain side
    xx = np.linspace(0, 1, w, dtype=np.float32)[None, :]
    yy = np.linspace(0, 1, h, dtype=np.float32)[:, None]
    refl_wave = np.clip((orig_luma - 0.08) * 1.15, 0.0, 0.35) * (0.45 + 0.55 * np.exp(-((xx - 0.55) / 0.14) ** 2))
    # Add diagonal delicate window-pane reflection
    diag = np.exp(-(((xx - 0.56) + (yy - 0.44) * 0.22) / 0.045) ** 2) * 0.065
    sheen_a = np.clip(refl_wave * 0.42 + diag, 0.0, 0.24)
    # Screen edge inner bezel recession shadow
    sm_f = screen_mask.astype(np.float32) / 255.0
    inv_blur = np.asarray(Image.fromarray(255 - screen_mask, "L").filter(ImageFilter.GaussianBlur(radius=11)), dtype=np.float32) / 255.0
    edge_shadow = np.clip(inv_blur * 1.45, 0.0, 0.72)

    # Combine shadow (dark) + sheen (cool white) premultiplied properly into RGBA
    a_tot = np.clip(edge_shadow + sheen_a * (1.0 - edge_shadow), 0.0, 1.0)
    safe_a = np.maximum(a_tot, 1e-4)
    c_sheen = np.array([0.82, 0.87, 0.96], dtype=np.float32)
    glass_arr[:, :, 0] = (c_sheen[0] * sheen_a * (1.0 - edge_shadow)) / safe_a * 255.0
    glass_arr[:, :, 1] = (c_sheen[1] * sheen_a * (1.0 - edge_shadow)) / safe_a * 255.0
    glass_arr[:, :, 2] = (c_sheen[2] * sheen_a * (1.0 - edge_shadow)) / safe_a * 255.0
    glass_arr[:, :, 3] = a_tot * sm_f * 255.0

    glass_img = Image.fromarray(np.clip(glass_arr, 0, 255).astype(np.uint8), "RGBA")
    glass_cropped, (gx0, gy0, gx1, gy1) = crop_to_alpha(glass_img, pad=2)
    glass_path = os.path.join(DRAWABLE_DIR, "room_tv_glass.webp")
    glass_cropped.save(glass_path, "WEBP", quality=86, method=6)

    # 4. Blender 3D VHS Case & Curved Shadow Catcher
    vhs_graded = Image.fromarray(grade_nocturnal_vhs(np.asarray(vhs_case_img)), "RGBA")
    vhs_cropped, (vx0, vy0, vx1, vy1) = crop_to_alpha(vhs_graded, pad=4)
    vhs_path = os.path.join(DRAWABLE_DIR, "room_vhs_case.webp")
    vhs_cropped.save(vhs_path, "WEBP", quality=88, method=6)

    # Soften & keep shadow strictly dark-neutral alpha
    sh_arr = np.asarray(vhs_shadow_img, dtype=np.float32)
    sh_arr[:, :, :3] = 0.0
    sh_arr[:, :, 3] = np.clip(sh_arr[:, :, 3] * 0.82, 0, 255)
    sh_cropped, (hx0, hy0, hx1, hy1) = crop_to_alpha(Image.fromarray(sh_arr.astype(np.uint8), "RGBA"), pad=6)
    sh_path = os.path.join(DRAWABLE_DIR, "room_vhs_shadow.webp")
    sh_cropped.save(sh_path, "WEBP", quality=85, method=6)

    # Convert Blender spine quad from full 840x260 render coords into cropped vhs_case coords
    vw_full, vh_full = vhs_meta["imageSize"]
    cw_v, ch_v = vhs_cropped.size
    vhs_local_spine = [
        [
            round((p[0] * vw_full - vx0) / float(cw_v), 5),
            round((p[1] * vh_full - vy0) / float(ch_v), 5),
        ]
        for p in vhs_meta["spineQuad"]
    ]

    # Place VHS naturally flush on top of the silver CRT crown in 16:9 scene coords
    # TV crown center sits around x=0.625, y=0.252; full Blender frame maps width ~0.275
    vhs_full_w = 0.278
    vhs_full_h = vhs_full_w * (w / float(h)) * (vh_full / float(vw_full))
    vhs_full_x = 0.482
    vhs_full_y = 0.162

    def map_subrect(ox0, oy0, ox1, oy1):
        return [
            round(vhs_full_x + (ox0 / float(vw_full)) * vhs_full_w, 5),
            round(vhs_full_y + (oy0 / float(vh_full)) * vhs_full_h, 5),
            round(((ox1 - ox0) / float(vw_full)) * vhs_full_w, 5),
            round(((oy1 - oy0) / float(vh_full)) * vhs_full_h, 5),
        ]

    vhs_rest_rect = map_subrect(vx0, vy0, vx1, vy1)
    vhs_shadow_rect = map_subrect(hx0, hy0, hx1, hy1)

    geom = {
        "sceneWidth": w,
        "sceneHeight": h,
        "tvShellRect": [round(sx0 / w, 5), round(sy0 / h, 5), round((sx1 - sx0) / w, 5), round((sy1 - sy0) / h, 5)],
        "tvGlassRect": [round(gx0 / w, 5), round(gy0 / h, 5), round((gx1 - gx0) / w, 5), round((gy1 - gy0) / h, 5)],
        "screenQuad": SCREEN_QUAD_N,
        "vhsRestRect": vhs_rest_rect,
        "vhsShadowRect": vhs_shadow_rect,
        "vhsLocalSpineQuad": vhs_local_spine,
        "vhsTiltDeg": 0.6,
        "vcrFasciaRect": [0.523, 0.686, 0.232, 0.172],
        "curtainBounds": [0.0, 0.0, 0.425, 0.840],
        "spillOrigin": [0.635, 0.500],
        "deskOrigin": [0.635, 0.885],
    }
    os.makedirs(os.path.dirname(GEOM_OUT), exist_ok=True)
    with open(GEOM_OUT, "w") as f:
        json.dump(geom, f, indent=2)

    # Print sizes
    total = 0
    for fn in ["room_bg.webp", "room_tv_shell.webp", "room_tv_glass.webp", "room_vhs_case.webp", "room_vhs_shadow.webp"]:
        sz = os.path.getsize(os.path.join(DRAWABLE_DIR, fn))
        total += sz
        print(f"  {fn:22s}: {sz/1024:.1f} KB")
    print(f"  TOTAL                 : {total/1024:.1f} KB")
    print("Saved", GEOM_OUT)

    # Render composite visual verification image
    comp = room_graded.convert("RGBA")
    # Simulate subtle warm rose desk glow matching a sample dark cover
    spill = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    sd = ImageDraw.Draw(spill)
    sd.ellipse([w * 0.42, h * 0.78, w * 0.86, h * 1.04], fill=(232, 92, 146, 56))
    sd.ellipse([w * 0.34, h * 0.24, w * 0.84, h * 0.80], fill=(232, 92, 146, 22))
    spill = spill.filter(ImageFilter.GaussianBlur(radius=65))
    comp = Image.alpha_composite(comp, spill)

    # Simple sample glowing tube screen behind cutout
    tube = Image.new("RGBA", (int(w * 0.27), int(h * 0.40)), (32, 16, 26, 255))
    td = ImageDraw.Draw(tube)
    td.ellipse([tube.width * 0.32, tube.height * 0.22, tube.width * 0.62, tube.height * 0.56], fill=(238, 165, 194, 240))
    tube = tube.filter(ImageFilter.GaussianBlur(radius=12))
    # Scanlines
    tarr = np.asarray(tube, dtype=np.float32)
    yy_t = np.arange(tube.height, dtype=np.float32)[:, None]
    tarr[:, :, :3] *= (0.88 + 0.12 * np.cos(yy_t * math.pi * 0.9) ** 2)[:, :, None]
    comp.paste(Image.fromarray(np.clip(tarr, 0, 255).astype(np.uint8), "RGBA"), (gx0, gy0))

    # TV shell on top of tube + glass reflection
    comp.alpha_composite(shell_cropped, (sx0, sy0))
    comp.alpha_composite(glass_cropped, (gx0, gy0))

    # Blender VHS shadow + slipcase on top of TV crown
    sh_px = (int(vhs_shadow_rect[0] * w), int(vhs_shadow_rect[1] * h))
    sh_sz = (int(vhs_shadow_rect[2] * w), int(vhs_shadow_rect[3] * h))
    comp.alpha_composite(sh_cropped.resize(sh_sz, Image.Resampling.LANCZOS), sh_px)

    vc_px = (int(vhs_rest_rect[0] * w), int(vhs_rest_rect[1] * h))
    vc_sz = (int(vhs_rest_rect[2] * w), int(vhs_rest_rect[3] * h))
    vhs_placed = vhs_cropped.resize(vc_sz, Image.Resampling.LANCZOS)
    comp.alpha_composite(vhs_placed, vc_px)

    # Perspective-mapped sample spine label
    lw, lh = 640, 96
    lbl = Image.new("RGBA", (lw, lh), (18, 16, 20, 232))
    ld = ImageDraw.Draw(lbl)
    ld.rectangle([0, 0, lw, 3], fill=(232, 118, 160, 200))
    ld.rectangle([12, 12, 84, 84], fill=(140, 56, 92, 240))
    f_t = ImageFont.truetype(FONT_SEMI, 34)
    f_a = ImageFont.truetype(FONT_MED, 22)
    ld.text((104, 16), "Midnight Signal", font=f_t, fill=(242, 238, 240, 238))
    ld.text((104, 56), "Valen Room Test", font=f_a, fill=(182, 176, 180, 205))
    dst_pts = [
        (vc_px[0] + p[0] * vc_sz[0], vc_px[1] + p[1] * vc_sz[1])
        for p in vhs_local_spine
    ]
    coeffs = find_perspective_coeffs([(0, 0), (lw, 0), (lw, lh), (0, lh)], dst_pts)
    warped = lbl.transform((w, h), Image.Transform.PERSPECTIVE, coeffs, Image.Resampling.BICUBIC)
    comp = Image.alpha_composite(comp, warped)

    comp.convert("RGB").save(VERIFY_OUT)
    print("Saved", VERIFY_OUT)


if __name__ == "__main__":
    main()
