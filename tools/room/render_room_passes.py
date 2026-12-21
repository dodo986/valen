# SPDX-License-Identifier: GPL-3.0-only
"""Render all 7 pixel-locked Cycles multi-pass plates for Valen's Room scene and export landmarks.

Usage:
    blender -b tools/room/valen_room.blend --python tools/room/render_room_passes.py
"""
import json
import math
import os
import sys

import bpy
from bpy_extras.object_utils import world_to_camera_view
from mathutils import Vector

SCRATCH_DIR = "/home/dodo986/.gemini/antigravity/brain/9051e176-fc91-4cdf-8f2a-8060c19dc7f7/scratch/room_render"
os.makedirs(SCRATCH_DIR, exist_ok=True)


def set_ray_visibility(obj, camera=True, diffuse=True, glossy=True, transmission=True, shadow=True):
    obj.visible_camera = camera
    obj.visible_diffuse = diffuse
    obj.visible_glossy = glossy
    obj.visible_transmission = transmission
    obj.visible_shadow = shadow


def col_objects(name):
    col = bpy.data.collections.get(name)
    return list(col.all_objects) if col else []


def proj(scene, cam, world_pt):
    p = world_to_camera_view(scene, cam, world_pt)
    return [float(p.x), float(1.0 - p.y)]


def export_raw_geometry(scene, cam):
    def get_lm(name):
        obj = bpy.data.objects.get(name)
        return obj.matrix_world.translation.copy()

    scr_tl = proj(scene, cam, get_lm("LM_Screen_TL"))
    scr_tr = proj(scene, cam, get_lm("LM_Screen_TR"))
    scr_br = proj(scene, cam, get_lm("LM_Screen_BR"))
    scr_bl = proj(scene, cam, get_lm("LM_Screen_BL"))

    # Compute horizontal perspective yaw from left vs right camera-space screen edges
    p3_tl = world_to_camera_view(scene, cam, get_lm("LM_Screen_TL"))
    p3_tr = world_to_camera_view(scene, cam, get_lm("LM_Screen_TR"))
    dx_cam = (p3_tr.x - p3_tl.x) * 1.45  # camera-width scale ~1.45m at depth 1.45m
    dz_cam = p3_tr.z - p3_tl.z
    screen_rot_y = math.degrees(math.atan2(dz_cam, max(dx_cam, 1e-4)))

    fas_tl = proj(scene, cam, get_lm("LM_Fascia_TL"))
    fas_tr = proj(scene, cam, get_lm("LM_Fascia_TR"))
    fas_br = proj(scene, cam, get_lm("LM_Fascia_BR"))
    fas_bl = proj(scene, cam, get_lm("LM_Fascia_BL"))

    vhs_tl = proj(scene, cam, get_lm("LM_VHS_Spine_TL"))
    vhs_tr = proj(scene, cam, get_lm("LM_VHS_Spine_TR"))
    vhs_br = proj(scene, cam, get_lm("LM_VHS_Spine_BR"))
    vhs_bl = proj(scene, cam, get_lm("LM_VHS_Spine_BL"))

    # Curtain bounding box & center moonlight seam projected to camera space
    res_x = scene.render.resolution_x
    res_y = scene.render.resolution_y
    c_left = bpy.data.objects.get("Curtain_Left")
    c_right = bpy.data.objects.get("Curtain_Right")
    cu_min, cv_min, cu_max, cv_max = 1.0, 1.0, 0.0, 0.0
    seam_us = []
    for c_obj in (c_left, c_right):
        mw = c_obj.matrix_world
        for v in c_obj.data.vertices:
            pt = mw @ v.co
            u, vv = proj(scene, cam, pt)
            cu_min = min(cu_min, u)
            cv_min = min(cv_min, vv)
            cu_max = max(cu_max, u)
            cv_max = max(cv_max, vv)
            if abs(pt.x - (-0.53)) < 0.025 and 0.15 < pt.z < 0.65:
                seam_us.append(u)

    # Trim curtain bottom slightly above desk plane so shader cloth wind never moves headphones
    desk_back_pt = Vector((-0.53, 0.39, 0.005))
    _, desk_back_v = proj(scene, cam, desk_back_pt)
    cv_max = min(cv_max, desk_back_v)
    curtain_bounds = [
        round(max(0.0, cu_min), 5),
        round(max(0.0, cv_min), 5),
        round(min(1.0, cu_max - max(0.0, cu_min)), 5),
        round(min(1.0, cv_max - max(0.0, cv_min)), 5),
    ]
    curtain_seam_x = round(sum(seam_us) / max(len(seam_us), 1), 5)

    # Anchor points for ambient spill & desk center
    scr_center = (get_lm("LM_Screen_TL") + get_lm("LM_Screen_BR")) * 0.5
    desk_front_center = Vector((0.115, -0.22, 0.0))
    spill_origin = [round(x, 5) for x in proj(scene, cam, scr_center)]
    desk_origin = [round(x, 5) for x in proj(scene, cam, desk_front_center)]

    # Top bezel/VCR slope angles in image pixels
    fdx = (fas_br[0] - fas_bl[0]) * res_x
    fdy = (fas_br[1] - fas_bl[1]) * res_y
    fascia_roll_deg = round(math.degrees(math.atan2(fdy, fdx)), 3)

    vdx = (vhs_br[0] - vhs_bl[0]) * res_x
    vdy = (vhs_br[1] - vhs_bl[1]) * res_y
    vhs_slope_deg = round(math.degrees(math.atan2(vdy, vdx)), 3)

    raw = {
        "sceneWidth": res_x,
        "sceneHeight": res_y,
        "screenQuad": [
            [round(scr_tl[0], 5), round(scr_tl[1], 5)],
            [round(scr_tr[0], 5), round(scr_tr[1], 5)],
            [round(scr_br[0], 5), round(scr_br[1], 5)],
            [round(scr_bl[0], 5), round(scr_bl[1], 5)],
        ],
        "screenRotationY": round(abs(screen_rot_y), 2),
        "fasciaQuad": [
            [round(fas_tl[0], 5), round(fas_tl[1], 5)],
            [round(fas_tr[0], 5), round(fas_tr[1], 5)],
            [round(fas_br[0], 5), round(fas_br[1], 5)],
            [round(fas_bl[0], 5), round(fas_bl[1], 5)],
        ],
        "vcrFasciaRollDeg": fascia_roll_deg,
        "vhsSpineQuad": [
            [round(vhs_tl[0], 5), round(vhs_tl[1], 5)],
            [round(vhs_tr[0], 5), round(vhs_tr[1], 5)],
            [round(vhs_br[0], 5), round(vhs_br[1], 5)],
            [round(vhs_bl[0], 5), round(vhs_bl[1], 5)],
        ],
        "vhsTiltDeg": vhs_slope_deg,
        "curtainBounds": curtain_bounds,
        "curtainSeamX": curtain_seam_x,
        "spillOrigin": spill_origin,
        "deskOrigin": desk_origin,
    }
    raw_path = os.path.join(SCRATCH_DIR, "raw_geometry.json")
    with open(raw_path, "w") as f:
        json.dump(raw, f, indent=2)
    print("Exported", raw_path)


def ensure_pass_materials():
    """Return (mat_emit, mat_hold, mat_glass), creating them if purged on blend save."""
    def get_or_build_emit():
        m = bpy.data.materials.get("Mat_Screen_WhiteEmit")
        if m is None:
            m = bpy.data.materials.new("Mat_Screen_WhiteEmit")
            m.use_nodes = True
            nt = m.node_tree
            nt.nodes.clear()
            out = nt.nodes.new("ShaderNodeOutputMaterial")
            em = nt.nodes.new("ShaderNodeEmission")
            em.inputs["Color"].default_value = (1.0, 1.0, 1.0, 1.0)
            em.inputs["Strength"].default_value = 10.5
            nt.links.new(em.outputs["Emission"], out.inputs["Surface"])
        return m

    def get_or_build_hold():
        m = bpy.data.materials.get("Mat_Screen_Holdout")
        if m is None:
            m = bpy.data.materials.new("Mat_Screen_Holdout")
            m.use_nodes = True
            nt = m.node_tree
            nt.nodes.clear()
            out = nt.nodes.new("ShaderNodeOutputMaterial")
            hold = nt.nodes.new("ShaderNodeHoldout")
            nt.links.new(hold.outputs["Holdout"], out.inputs["Surface"])
        return m

    def get_or_build_glass():
        m = bpy.data.materials.get("Mat_Screen_GlassReflect")
        if m is None:
            m = bpy.data.materials.new("Mat_Screen_GlassReflect")
            m.use_nodes = True
            nt = m.node_tree
            nt.nodes.clear()
            out = nt.nodes.new("ShaderNodeOutputMaterial")
            transp = nt.nodes.new("ShaderNodeBsdfTransparent")
            gloss = nt.nodes.new("ShaderNodeBsdfGlossy")
            gloss.inputs["Color"].default_value = (0.94, 0.96, 1.0, 1.0)
            gloss.inputs["Roughness"].default_value = 0.045
            lw = nt.nodes.new("ShaderNodeLayerWeight")
            lw.inputs["Blend"].default_value = 0.22
            ramp = nt.nodes.new("ShaderNodeValToRGB")
            ramp.color_ramp.elements[0].position = 0.0
            ramp.color_ramp.elements[0].color = (0.045, 0.045, 0.045, 1.0)
            ramp.color_ramp.elements[1].position = 0.85
            ramp.color_ramp.elements[1].color = (0.28, 0.28, 0.28, 1.0)
            nt.links.new(lw.outputs["Facing"], ramp.inputs["Fac"])
            mix_sh = nt.nodes.new("ShaderNodeMixShader")
            nt.links.new(ramp.outputs["Color"], mix_sh.inputs["Fac"])
            nt.links.new(transp.outputs["BSDF"], mix_sh.inputs[1])
            nt.links.new(gloss.outputs["BSDF"], mix_sh.inputs[2])
            nt.links.new(mix_sh.outputs["Shader"], out.inputs["Surface"])
        return m

    return get_or_build_emit(), get_or_build_hold(), get_or_build_glass()


def main():
    only_tv = "--only-tv" in sys.argv
    scene = bpy.context.scene
    cam = scene.camera
    scene.render.image_settings.file_format = "PNG"

    export_raw_geometry(scene, cam)

    arch_objs = col_objects("Room_Architecture")
    curt_objs = col_objects("Room_Curtains")
    desk_objs = col_objects("Room_Desk")
    prop_objs = col_objects("Room_Props")
    room_objs = arch_objs + curt_objs + desk_objs + prop_objs

    crt_all = col_objects("Hero_CRT")
    scr_obj = bpy.data.objects.get("CRT_Screen_Glass")
    front_shell = bpy.data.objects.get("CRT_FrontShell")
    inner_bezel = bpy.data.objects.get("CRT_InnerBezel")
    crt_body = [o for o in crt_all if o != scr_obj and o.type != "EMPTY"]

    vhs_sleeve = bpy.data.objects.get("Hero_VHS_Sleeve")
    vhs_cass = bpy.data.objects.get("Hero_VHS_Cassette")
    vhs_shadow = bpy.data.objects.get("VHS_CrownShadow")
    night_sky = bpy.data.objects.get("Night_Sky_Backdrop")
    lights = col_objects("Lighting")

    mat_emit, mat_hold, mat_glass = ensure_pass_materials()
    mat_silver = front_shell.data.materials[0]
    mat_char = inner_bezel.data.materials[0]

    world_bg = next((n for n in scene.world.node_tree.nodes if n.type == "BACKGROUND"), None)
    saved_world_strength = world_bg.inputs["Strength"].default_value if world_bg else 0.32
    saved_lights = {l.name: l.hide_render for l in lights}

    def set_room_lights(on):
        for l in lights:
            l.hide_render = (not on) if on else True
        if world_bg is not None:
            world_bg.inputs["Strength"].default_value = saved_world_strength if on else 0.0
        if night_sky is not None:
            night_sky.hide_render = not on

    def set_vhs(show_case=False, cast_shadow=False, show_catcher=False):
        for o in (vhs_sleeve, vhs_cass):
            if o is not None:
                o.hide_render = not (show_case or cast_shadow)
                set_ray_visibility(o, camera=show_case, diffuse=(show_case or cast_shadow), glossy=(show_case or cast_shadow), shadow=(show_case or cast_shadow))
        if vhs_shadow is not None:
            vhs_shadow.hide_render = not show_catcher
            set_ray_visibility(vhs_shadow, camera=show_catcher, diffuse=False, glossy=False, shadow=True)

    # ── Pass 1: room_bg (unlit room + curtains + desk + props + TV shadow occlusion) ──
    if not only_tv:
        set_room_lights(True)
        for o in room_objs:
            if o.type != "EMPTY":
                o.hide_render = False
                set_ray_visibility(o, camera=True)
        for o in crt_body:
            o.hide_render = False
            set_ray_visibility(o, camera=False, diffuse=True, glossy=True, shadow=True)
        set_vhs(show_case=False, cast_shadow=True, show_catcher=False)
        scr_obj.hide_render = True
        scene.render.film_transparent = False
        scene.render.image_settings.color_mode = "RGB"
        scene.cycles.samples = 96
        scene.render.filepath = os.path.join(SCRATCH_DIR, "bg_full.png")
        bpy.ops.render.render(write_still=True)

        # ── Pass 2: room_spill_map (100% physically raytraced CRT light bounce onto desk & props) ──
        set_room_lights(False)
        scr_obj.hide_render = False
        scr_obj.data.materials[0] = mat_emit
        set_ray_visibility(scr_obj, camera=False, diffuse=True, glossy=True, transmission=True, shadow=False)
        scene.cycles.samples = 64
        scene.render.filepath = os.path.join(SCRATCH_DIR, "spill_map_full.png")
        bpy.ops.render.render(write_still=True)

    # ── Pass 3: room_tv_shell (CRT cabinet with razor-sharp Holdout curved aperture) ──
    set_room_lights(True)
    for o in room_objs:
        if o.type != "EMPTY":
            set_ray_visibility(o, camera=False, diffuse=True, glossy=True, shadow=True)
    set_vhs(show_case=False, cast_shadow=False, show_catcher=False)
    for o in crt_body:
        o.hide_render = False
        set_ray_visibility(o, camera=True)
    scr_obj.hide_render = False
    scr_obj.data.materials[0] = mat_hold
    set_ray_visibility(scr_obj, camera=True, diffuse=False, glossy=False, transmission=False, shadow=False)
    scene.render.film_transparent = True
    scene.render.image_settings.color_mode = "RGBA"
    scene.cycles.samples = 96
    scene.render.filepath = os.path.join(SCRATCH_DIR, "tv_shell_full.png")
    bpy.ops.render.render(write_still=True)

    # ── Pass 4: room_tv_spill (CRT emission bounce on brushed silver bezel & lower VCR deck) ──
    set_room_lights(False)
    scr_obj.data.materials[0] = mat_emit
    set_ray_visibility(scr_obj, camera=False, diffuse=True, glossy=True, transmission=True, shadow=False)
    scene.cycles.samples = 64
    scene.render.filepath = os.path.join(SCRATCH_DIR, "tv_spill_full.png")
    bpy.ops.render.render(write_still=True)

    if not only_tv:
        # ── Pass 5: room_tv_glass (Curved glass specular reflections masked by bezel Holdout) ──
        set_room_lights(True)
        for o in crt_body:
            set_ray_visibility(o, camera=False, diffuse=True, glossy=True, shadow=True)
        front_shell.data.materials[0] = mat_hold
        inner_bezel.data.materials[0] = mat_hold
        set_ray_visibility(front_shell, camera=True, diffuse=False, glossy=False, transmission=False, shadow=False)
        set_ray_visibility(inner_bezel, camera=True, diffuse=False, glossy=False, transmission=False, shadow=False)
        scr_obj.data.materials[0] = mat_glass
        set_ray_visibility(scr_obj, camera=True, diffuse=False, glossy=False, transmission=True, shadow=False)
        scene.cycles.samples = 48
        scene.render.filepath = os.path.join(SCRATCH_DIR, "tv_glass_full.png")
        bpy.ops.render.render(write_still=True)

        # Restore shell & bezel materials cleanly
        front_shell.data.materials[0] = mat_silver
        inner_bezel.data.materials[0] = mat_char

        # ── Pass 6: room_vhs_case (Hero hollow slipcase + inner cassette) ──
        for o in crt_body:
            set_ray_visibility(o, camera=False, diffuse=True, glossy=True, shadow=True)
        scr_obj.hide_render = True
        set_vhs(show_case=True, cast_shadow=False, show_catcher=False)
        scene.cycles.samples = 64
        scene.render.filepath = os.path.join(SCRATCH_DIR, "vhs_case_full.png")
        bpy.ops.render.render(write_still=True)

        # ── Pass 7: room_vhs_shadow (Curved TV-crown contact shadow catcher) ──
        set_vhs(show_case=False, cast_shadow=True, show_catcher=True)
        scene.cycles.samples = 48
        scene.render.filepath = os.path.join(SCRATCH_DIR, "vhs_shadow_full.png")
        bpy.ops.render.render(write_still=True)

    # Restore clean interactive state
    for l in lights:
        l.hide_render = saved_lights[l.name]
    print("Cycles passes complete in", SCRATCH_DIR, "(only_tv=" + str(only_tv) + ")")


if __name__ == "__main__":
    main()
