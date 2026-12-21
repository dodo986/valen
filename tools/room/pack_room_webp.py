# SPDX-License-Identifier: GPL-3.0-only
"""Crop intermediate 1600x900 Cycles PNG passes, enforce razor-sharp alpha masks,
encode WebP assets into composeResources/drawable/, and finalize room_geometry.json.
"""
import json
import os
from PIL import Image, ImageChops

SCRATCH_DIR = "/home/dodo986/.gemini/antigravity/brain/9051e176-fc91-4cdf-8f2a-8060c19dc7f7/scratch/room_render"
OUT_RES = "/home/dodo986/Projects/valen/ui/src/commonMain/composeResources/drawable"
GEOM_OUT = "/home/dodo986/Projects/valen/tools/room/room_geometry.json"


def norm_rect(box, w, h):
    x0, y0, x1, y1 = box
    return [
        round(x0 / w, 5),
        round(y0 / h, 5),
        round((x1 - x0) / w, 5),
        round((y1 - y0) / h, 5),
    ]


def padded_alpha_bbox(img_rgba, pad, w, h, thresh=5):
    clean_a = img_rgba.getchannel("A").point(lambda p: 255 if p > thresh else 0)
    bbox = clean_a.getbbox()
    assert bbox is not None, "Empty alpha channel in rendered pass"
    x0 = max(0, bbox[0] - pad)
    y0 = max(0, bbox[1] - pad)
    x1 = min(w, bbox[2] + pad)
    y1 = min(h, bbox[3] + pad)
    return (x0, y0, x1, y1)


def find_tube_cutout_bbox(shell_full_rgba, screen_quad, w, h):
    """Find the exact pixel bounding box of the transparent screen opening inside tv_shell."""
    # Sample region bounded by inner screen landmarks expanded generously by 32px
    us = [p[0] for p in screen_quad]
    vs = [p[1] for p in screen_quad]
    rx0 = max(0, int(min(us) * w) - 36)
    ry0 = max(0, int(min(vs) * h) - 36)
    rx1 = min(w, int(max(us) * w) + 36)
    ry1 = min(h, int(max(vs) * h) + 36)
    alpha = shell_full_rgba.getchannel("A")

    # Find min/max coordinates inside region where alpha < 252 (aperture interior)
    min_x, min_y, max_x, max_y = w, h, 0, 0
    pix = alpha.load()
    for y in range(ry0, ry1):
        for x in range(rx0, rx1):
            if pix[x, y] < 252:
                if x < min_x:
                    min_x = x
                if y < min_y:
                    min_y = y
                if x > max_x:
                    max_x = x
                if y > max_y:
                    max_y = y
    # Expand +3px behind Holdout bevel lip so rounded corners never leak gaps
    tx0 = max(0, min_x - 3)
    ty0 = max(0, min_y - 3)
    tx1 = min(w, max_x + 4)
    ty1 = min(h, max_y + 4)
    return (tx0, ty0, tx1, ty1)


def main():
    with open(os.path.join(SCRATCH_DIR, "raw_geometry.json")) as f:
        raw = json.load(f)
    w = raw["sceneWidth"]
    h = raw["sceneHeight"]

    # 1. Backdrop (RGB)
    bg = Image.open(os.path.join(SCRATCH_DIR, "bg_full.png")).convert("RGB")
    bg.save(os.path.join(OUT_RES, "room_bg.webp"), "WEBP", quality=88, method=6)

    # 2. Raytraced room light-spill map (RGB)
    spill = Image.open(os.path.join(SCRATCH_DIR, "spill_map_full.png")).convert("RGB")
    spill.save(os.path.join(OUT_RES, "room_spill_map.webp"), "WEBP", quality=86, method=6)

    # 3. TV Shell (tightly cropped RGBA + razor-sharp Holdout hole)
    shell_full = Image.open(os.path.join(SCRATCH_DIR, "tv_shell_full.png")).convert("RGBA")
    shell_box = padded_alpha_bbox(shell_full, pad=4, w=w, h=h)
    shell_crop = shell_full.crop(shell_box)
    shell_crop.save(os.path.join(OUT_RES, "room_tv_shell.webp"), "WEBP", quality=90, method=6)

    # 4. Raytraced TV Bezel Spill (EXACT same crop box as tv_shell, masked strictly by shell alpha!)
    tv_spill_full = Image.open(os.path.join(SCRATCH_DIR, "tv_spill_full.png")).convert("RGBA")
    tv_spill_crop = tv_spill_full.crop(shell_box)
    shell_alpha = shell_crop.getchannel("A")
    # Zero out RGB wherever shell_alpha == 0 (inside CRT opening and outside TV cabinet)
    r, g, b, _ = tv_spill_crop.split()
    zero_mask = shell_alpha
    r = ImageChops.multiply(r, zero_mask)
    g = ImageChops.multiply(g, zero_mask)
    b = ImageChops.multiply(b, zero_mask)
    tv_spill_clean = Image.merge("RGBA", (r, g, b, shell_alpha))
    tv_spill_clean.save(os.path.join(OUT_RES, "room_tv_spill.webp"), "WEBP", quality=88, method=6)

    # 5. Curved CRT Glass Reflection (tightly cropped RGBA)
    glass_full = Image.open(os.path.join(SCRATCH_DIR, "tv_glass_full.png")).convert("RGBA")
    glass_box = padded_alpha_bbox(glass_full, pad=3, w=w, h=h)
    glass_crop = glass_full.crop(glass_box)
    glass_crop.save(os.path.join(OUT_RES, "room_tv_glass.webp"), "WEBP", quality=88, method=6)

    # 6. Hero VHS Slipcase (tightly cropped RGBA)
    vhs_full = Image.open(os.path.join(SCRATCH_DIR, "vhs_case_full.png")).convert("RGBA")
    vhs_box = padded_alpha_bbox(vhs_full, pad=3, w=w, h=h)
    vhs_crop = vhs_full.crop(vhs_box)
    vhs_crop.save(os.path.join(OUT_RES, "room_vhs_case.webp"), "WEBP", quality=90, method=6)

    # 7. Curved TV-crown VHS Contact Shadow (bounded to crown ROI around vhs_box to ignore OIDN edge dust)
    shadow_full = Image.open(os.path.join(SCRATCH_DIR, "vhs_shadow_full.png")).convert("RGBA")
    roi = (
        max(0, vhs_box[0] - 48),
        max(0, vhs_box[1]),
        min(w, vhs_box[2] + 48),
        min(h, vhs_box[3] + 36),
    )
    roi_alpha = shadow_full.crop(roi).getchannel("A").point(lambda p: 255 if p > 6 else 0)
    roi_bbox = roi_alpha.getbbox()
    if roi_bbox is not None:
        shadow_box = (
            max(0, roi[0] + roi_bbox[0] - 4),
            max(0, roi[1] + roi_bbox[1] - 4),
            min(w, roi[0] + roi_bbox[2] + 4),
            min(h, roi[1] + roi_bbox[3] + 4),
        )
    else:
        shadow_box = (
            max(0, vhs_box[0] - 12),
            max(0, vhs_box[3] - 12),
            min(w, vhs_box[2] + 12),
            min(h, vhs_box[3] + 14),
        )
    shadow_crop = shadow_full.crop(shadow_box)
    shadow_crop.save(os.path.join(OUT_RES, "room_vhs_shadow.webp"), "WEBP", quality=86, method=6)

    # Compute exact TubeRect from Holdout opening pixels
    tube_box = find_tube_cutout_bbox(shell_full, raw["screenQuad"], w, h)

    # Map FasciaQuad & VHS SpineQuad into normalized rectangles
    fq = raw["fasciaQuad"]
    fx0 = min(p[0] for p in fq)
    fy0 = min(p[1] for p in fq)
    fx1 = max(p[0] for p in fq)
    fy1 = max(p[1] for p in fq)

    # Express VHS spine quad normalized INSIDE vhs_box
    vq = raw["vhsSpineQuad"]
    vx0_n, vy0_n, vw_n, vh_n = norm_rect(vhs_box, w, h)
    vhs_local_quad = [
        [round((p[0] - vx0_n) / vw_n, 5), round((p[1] - vy0_n) / vh_n, 5)]
        for p in vq
    ]
    slx0 = min(p[0] for p in vhs_local_quad)
    sly0 = min(p[1] for p in vhs_local_quad)
    slx1 = max(p[0] for p in vhs_local_quad)
    sly1 = max(p[1] for p in vhs_local_quad)

    geom = {
        "sceneWidth": w,
        "sceneHeight": h,
        "tvShellRect": norm_rect(shell_box, w, h),
        "tvGlassRect": norm_rect(glass_box, w, h),
        "tubeRect": norm_rect(tube_box, w, h),
        "screenRotationY": raw["screenRotationY"],
        "vhsRestRect": [vx0_n, vy0_n, vw_n, vh_n],
        "vhsShadowRect": norm_rect(shadow_box, w, h),
        "vhsSpineLabelRect": [round(slx0, 5), round(sly0, 5), round(slx1 - slx0, 5), round(sly1 - sly0, 5)],
        "vhsTiltDeg": raw["vhsTiltDeg"],
        "vhsSpineTiltDeg": raw["vhsTiltDeg"],
        "vcrFasciaRect": [round(fx0, 5), round(fy0, 5), round(fx1 - fx0, 5), round(fy1 - fy0, 5)],
        "vcrFasciaRollDeg": raw["vcrFasciaRollDeg"],
        "curtainBounds": raw["curtainBounds"],
        "curtainSeamX": raw["curtainSeamX"],
        "spillOrigin": raw["spillOrigin"],
        "deskOrigin": raw["deskOrigin"],
    }
    with open(GEOM_OUT, "w") as f:
        json.dump(geom, f, indent=2)

    total = 0
    for name in (
        "room_bg.webp",
        "room_spill_map.webp",
        "room_tv_shell.webp",
        "room_tv_spill.webp",
        "room_tv_glass.webp",
        "room_vhs_case.webp",
        "room_vhs_shadow.webp",
    ):
        p = os.path.join(OUT_RES, name)
        sz = os.path.getsize(p)
        total += sz
        im = Image.open(p)
        print(f"  {name:22s} {im.size[0]:4d}x{im.size[1]:<4d} {im.mode:4s} {sz/1024:6.1f} KB")
    print(f"Total drawable size: {total/1024:.1f} KB")
    print("Geometry:", json.dumps(geom, indent=2))


if __name__ == "__main__":
    main()
