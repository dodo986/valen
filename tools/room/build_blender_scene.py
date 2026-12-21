# SPDX-License-Identifier: GPL-3.0-only
"""Build Valen's detailed nocturnal bedroom + silver CRT/VCR combo 3D scene inside Blender.

Designed to run inside live Blender (via Blender MCP `execute_blender_code`) or headless
`blender --python tools/room/build_blender_scene.py`. Preserves Blender UI/addons by
clearing scene data rather than calling `read_factory_settings`.
"""
import math

import bpy
import bmesh
from mathutils import Euler, Vector


# ---------------------------------------------------------------------------
# Helpers: safe Blender 5.x utilities & collection management
# ---------------------------------------------------------------------------

def clear_scene_data():
    """Remove all objects and orphan datablocks cleanly without resetting Blender UI/addons."""
    for obj in list(bpy.data.objects):
        bpy.data.objects.remove(obj, do_unlink=True)
    for col in list(bpy.data.collections):
        bpy.data.collections.remove(col)
    for datablock in (
        bpy.data.meshes,
        bpy.data.materials,
        bpy.data.lights,
        bpy.data.cameras,
        bpy.data.curves,
        bpy.data.worlds,
        bpy.data.images,
    ):
        for item in list(datablock):
            if item.users == 0:
                datablock.remove(item)


def get_or_create_collection(name, parent=None):
    col = bpy.data.collections.get(name)
    if col is None:
        col = bpy.data.collections.new(name)
        target = parent if parent is not None else bpy.context.scene.collection
        target.children.link(col)
    return col


def link_to_collection(obj, col):
    for c in list(obj.users_collection):
        c.objects.unlink(obj)
    col.objects.link(obj)


def shade_smooth(obj, angle_deg=None):
    for p in obj.data.polygons:
        p.use_smooth = True
    if angle_deg is not None:
        # Clean crisp specular breaks on machined plastic edges (no pillow shading!)
        mod = obj.modifiers.new("EdgeSplit", "EDGE_SPLIT")
        mod.split_angle = math.radians(angle_deg)
        mod.use_edge_angle = True
        bpy.context.view_layer.objects.active = obj
        bpy.ops.object.modifier_apply(modifier=mod.name)


def set_bsdf_input(bsdf, name, value):
    if name in bsdf.inputs:
        bsdf.inputs[name].default_value = value


def make_empty(name, location, col, parent=None):
    empty = bpy.data.objects.new(name, None)
    empty.empty_display_type = "PLAIN_AXES"
    empty.empty_display_size = 0.022
    empty.location = location
    if parent is not None:
        empty.parent = parent
    link_to_collection(empty, col)
    return empty


def create_material(name):
    mat = bpy.data.materials.new(name)
    mat.use_fake_user = True
    if not mat.use_nodes:
        mat.use_nodes = True
    nt = mat.node_tree
    nt.nodes.clear()
    out = nt.nodes.new("ShaderNodeOutputMaterial")
    out.location = (420, 0)
    bsdf = nt.nodes.new("ShaderNodeBsdfPrincipled")
    bsdf.location = (80, 0)
    nt.links.new(bsdf.outputs["BSDF"], out.inputs["Surface"])
    return mat, nt, bsdf, out


# ---------------------------------------------------------------------------
# Procedural Materials (Blender 5.3 compatible sockets)
# ---------------------------------------------------------------------------

def build_materials():
    mats = {}

    # 1. Realistic dark walnut planks (linear longitudinal grain + fine pores, zero zebra bands)
    mat, nt, bsdf, _ = create_material("Mat_Walnut_Desk")
    tc = nt.nodes.new("ShaderNodeTexCoord")
    mp_grain = nt.nodes.new("ShaderNodeMapping")
    mp_grain.inputs["Scale"].default_value = (1.4, 24.0, 8.0)
    nt.links.new(tc.outputs["Object"], mp_grain.inputs["Vector"])

    grain_long = nt.nodes.new("ShaderNodeTexNoise")
    grain_long.inputs["Scale"].default_value = 3.2
    grain_long.inputs["Detail"].default_value = 8.0
    grain_long.inputs["Roughness"].default_value = 0.58
    grain_long.inputs["Distortion"].default_value = 0.55
    nt.links.new(mp_grain.outputs["Vector"], grain_long.inputs["Vector"])

    pores = nt.nodes.new("ShaderNodeTexNoise")
    pores.inputs["Scale"].default_value = 85.0
    pores.inputs["Detail"].default_value = 10.0
    pores.inputs["Roughness"].default_value = 0.72
    nt.links.new(mp_grain.outputs["Vector"], pores.inputs["Vector"])

    wood_ramp = nt.nodes.new("ShaderNodeValToRGB")
    wood_ramp.color_ramp.elements[0].position = 0.28
    wood_ramp.color_ramp.elements[0].color = (0.018, 0.011, 0.007, 1.0)
    wood_ramp.color_ramp.elements[1].position = 0.74
    wood_ramp.color_ramp.elements[1].color = (0.056, 0.034, 0.020, 1.0)
    nt.links.new(grain_long.outputs["Fac"], wood_ramp.inputs["Fac"])
    nt.links.new(wood_ramp.outputs["Color"], bsdf.inputs["Base Color"])

    rough_map = nt.nodes.new("ShaderNodeMapRange")
    rough_map.inputs["To Min"].default_value = 0.28
    rough_map.inputs["To Max"].default_value = 0.46
    nt.links.new(grain_long.outputs["Fac"], rough_map.inputs["Value"])
    nt.links.new(rough_map.outputs["Result"], bsdf.inputs["Roughness"])

    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.075
    bump.inputs["Distance"].default_value = 0.001
    nt.links.new(pores.outputs["Fac"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    set_bsdf_input(bsdf, "Specular IOR Level", 0.46)
    set_bsdf_input(bsdf, "Coat Weight", 0.14)
    set_bsdf_input(bsdf, "Coat Roughness", 0.24)
    mats["walnut"] = mat

    # 2. Matte dark slate-charcoal bedroom plaster wall
    mat, nt, bsdf, _ = create_material("Mat_Bedroom_Wall")
    tc = nt.nodes.new("ShaderNodeTexCoord")
    n1 = nt.nodes.new("ShaderNodeTexNoise")
    n1.inputs["Scale"].default_value = 14.0
    n1.inputs["Detail"].default_value = 7.0
    n1.inputs["Roughness"].default_value = 0.68
    nt.links.new(tc.outputs["Object"], n1.inputs["Vector"])
    n2 = nt.nodes.new("ShaderNodeTexNoise")
    n2.inputs["Scale"].default_value = 110.0
    n2.inputs["Detail"].default_value = 6.0
    nt.links.new(tc.outputs["Object"], n2.inputs["Vector"])

    wall_col = nt.nodes.new("ShaderNodeMix")
    wall_col.data_type = "RGBA"
    wall_col.inputs["A"].default_value = (0.036, 0.039, 0.049, 1.0)
    wall_col.inputs["B"].default_value = (0.054, 0.058, 0.072, 1.0)
    nt.links.new(n1.outputs["Fac"], wall_col.inputs["Factor"])
    nt.links.new(wall_col.outputs["Result"], bsdf.inputs["Base Color"])
    set_bsdf_input(bsdf, "Roughness", 0.90)
    set_bsdf_input(bsdf, "Specular IOR Level", 0.18)
    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.08
    bump.inputs["Distance"].default_value = 0.0018
    nt.links.new(n2.outputs["Fac"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    mats["wall"] = mat

    # 3. Satin painted dark wood trim (window casing, sill, frame)
    mat, _, bsdf, _ = create_material("Mat_Window_Trim")
    set_bsdf_input(bsdf, "Base Color", (0.050, 0.051, 0.058, 1.0))
    set_bsdf_input(bsdf, "Roughness", 0.44)
    set_bsdf_input(bsdf, "Specular IOR Level", 0.38)
    mats["trim"] = mat

    # 4. Heavy woven midnight slate-navy curtain fabric (ZERO red SSS!)
    mat, nt, bsdf, _ = create_material("Mat_Curtain_Fabric")
    tc = nt.nodes.new("ShaderNodeTexCoord")
    mp = nt.nodes.new("ShaderNodeMapping")
    mp.inputs["Scale"].default_value = (130.0, 130.0, 130.0)
    nt.links.new(tc.outputs["Object"], mp.inputs["Vector"])

    wx = nt.nodes.new("ShaderNodeTexWave")
    wx.wave_type = "BANDS"
    wx.bands_direction = "X"
    wx.inputs["Scale"].default_value = 1.6
    nt.links.new(mp.outputs["Vector"], wx.inputs["Vector"])

    wy = nt.nodes.new("ShaderNodeTexWave")
    wy.wave_type = "BANDS"
    wy.bands_direction = "Y"
    wy.inputs["Scale"].default_value = 1.6
    nt.links.new(mp.outputs["Vector"], wy.inputs["Vector"])

    weave_add = nt.nodes.new("ShaderNodeMath")
    weave_add.operation = "MULTIPLY_ADD"
    weave_add.inputs[1].default_value = 0.5
    nt.links.new(wx.outputs["Fac"], weave_add.inputs[0])
    nt.links.new(wy.outputs["Fac"], weave_add.inputs[2])

    slub = nt.nodes.new("ShaderNodeTexNoise")
    slub.inputs["Scale"].default_value = 16.0
    slub.inputs["Detail"].default_value = 5.0
    nt.links.new(tc.outputs["Object"], slub.inputs["Vector"])

    fab_col = nt.nodes.new("ShaderNodeMix")
    fab_col.data_type = "RGBA"
    fab_col.inputs["A"].default_value = (0.032, 0.038, 0.056, 1.0)
    fab_col.inputs["B"].default_value = (0.052, 0.062, 0.088, 1.0)
    nt.links.new(slub.outputs["Fac"], fab_col.inputs["Factor"])
    nt.links.new(fab_col.outputs["Result"], bsdf.inputs["Base Color"])
    set_bsdf_input(bsdf, "Roughness", 0.90)
    set_bsdf_input(bsdf, "Specular IOR Level", 0.16)
    set_bsdf_input(bsdf, "Sheen Weight", 0.70)
    set_bsdf_input(bsdf, "Sheen Roughness", 0.60)
    set_bsdf_input(bsdf, "Sheen Tint", (0.55, 0.68, 0.94, 1.0))
    set_bsdf_input(bsdf, "Subsurface Weight", 0.0)
    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.14
    bump.inputs["Distance"].default_value = 0.0012
    nt.links.new(weave_add.outputs["Value"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    mats["curtain"] = mat

    # 5. Dark brushed iron for curtain rod / rings / desk lamp
    mat, _, bsdf, _ = create_material("Mat_Dark_Iron")
    set_bsdf_input(bsdf, "Base Color", (0.065, 0.068, 0.075, 1.0))
    set_bsdf_input(bsdf, "Metallic", 0.85)
    set_bsdf_input(bsdf, "Roughness", 0.34)
    mats["iron"] = mat

    # 6. Window pane glass
    mat, _, bsdf, _ = create_material("Mat_Window_Glass")
    set_bsdf_input(bsdf, "Base Color", (0.86, 0.91, 0.99, 1.0))
    set_bsdf_input(bsdf, "Roughness", 0.04)
    set_bsdf_input(bsdf, "Transmission Weight", 0.92)
    set_bsdf_input(bsdf, "IOR", 1.50)
    mats["window_glass"] = mat

    # 7. Exterior night sky gradient + soft distant streetlight bokeh
    mat, nt, bsdf, out = create_material("Mat_Night_Exterior")
    nt.nodes.remove(bsdf)
    tc = nt.nodes.new("ShaderNodeTexCoord")
    sep = nt.nodes.new("ShaderNodeSeparateXYZ")
    nt.links.new(tc.outputs["Generated"], sep.inputs["Vector"])
    grad = nt.nodes.new("ShaderNodeValToRGB")
    grad.color_ramp.elements[0].position = 0.15
    grad.color_ramp.elements[0].color = (0.018, 0.028, 0.058, 1.0)
    grad.color_ramp.elements[1].position = 0.85
    grad.color_ramp.elements[1].color = (0.007, 0.012, 0.028, 1.0)
    nt.links.new(sep.outputs["Z"], grad.inputs["Fac"])

    vor = nt.nodes.new("ShaderNodeTexVoronoi")
    vor.inputs["Scale"].default_value = 9.0
    nt.links.new(tc.outputs["Generated"], vor.inputs["Vector"])
    bokeh = nt.nodes.new("ShaderNodeValToRGB")
    bokeh.color_ramp.elements[0].position = 0.0
    bokeh.color_ramp.elements[0].color = (0.20, 0.17, 0.12, 1.0)
    bokeh.color_ramp.elements[1].position = 0.18
    bokeh.color_ramp.elements[1].color = (0.0, 0.0, 0.0, 1.0)
    nt.links.new(vor.outputs["Distance"], bokeh.inputs["Fac"])

    add_sky = nt.nodes.new("ShaderNodeMix")
    add_sky.data_type = "RGBA"
    add_sky.blend_type = "ADD"
    add_sky.inputs["Factor"].default_value = 0.40
    nt.links.new(grad.outputs["Color"], add_sky.inputs["A"])
    nt.links.new(bokeh.outputs["Color"], add_sky.inputs["B"])

    em = nt.nodes.new("ShaderNodeEmission")
    em.inputs["Strength"].default_value = 2.0
    nt.links.new(add_sky.outputs["Result"], em.inputs["Color"])
    nt.links.new(em.outputs["Emission"], out.inputs["Surface"])
    mats["night_sky"] = mat

    # 8. Hero Brushed Satin-Silver CRT Cabinet (authentic late-90s Magnavox finish)
    mat, nt, bsdf, _ = create_material("Mat_CRT_Silver")
    tc = nt.nodes.new("ShaderNodeTexCoord")
    mp = nt.nodes.new("ShaderNodeMapping")
    mp.inputs["Scale"].default_value = (14.0, 190.0, 190.0)
    nt.links.new(tc.outputs["Object"], mp.inputs["Vector"])

    brush = nt.nodes.new("ShaderNodeTexNoise")
    brush.inputs["Scale"].default_value = 4.5
    brush.inputs["Detail"].default_value = 8.0
    brush.inputs["Roughness"].default_value = 0.65
    nt.links.new(mp.outputs["Vector"], brush.inputs["Vector"])

    mottle = nt.nodes.new("ShaderNodeTexNoise")
    mottle.inputs["Scale"].default_value = 14.0
    mottle.inputs["Detail"].default_value = 4.0
    nt.links.new(tc.outputs["Object"], mottle.inputs["Vector"])

    ao = nt.nodes.new("ShaderNodeAmbientOcclusion")
    ao.samples = 12
    ao.inputs["Distance"].default_value = 0.045

    col_mix = nt.nodes.new("ShaderNodeMix")
    col_mix.data_type = "RGBA"
    col_mix.inputs["A"].default_value = (0.34, 0.345, 0.36, 1.0)
    col_mix.inputs["B"].default_value = (0.41, 0.415, 0.43, 1.0)
    nt.links.new(mottle.outputs["Fac"], col_mix.inputs["Factor"])

    ao_mult = nt.nodes.new("ShaderNodeMix")
    ao_mult.data_type = "RGBA"
    ao_mult.blend_type = "MULTIPLY"
    ao_mult.inputs["Factor"].default_value = 0.58
    nt.links.new(col_mix.outputs["Result"], ao_mult.inputs["A"])
    nt.links.new(ao.outputs["Color"], ao_mult.inputs["B"])
    nt.links.new(ao_mult.outputs["Result"], bsdf.inputs["Base Color"])

    rough_map = nt.nodes.new("ShaderNodeMapRange")
    rough_map.inputs["To Min"].default_value = 0.28
    rough_map.inputs["To Max"].default_value = 0.40
    nt.links.new(brush.outputs["Fac"], rough_map.inputs["Value"])
    nt.links.new(rough_map.outputs["Result"], bsdf.inputs["Roughness"])

    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.03
    bump.inputs["Distance"].default_value = 0.0005
    nt.links.new(brush.outputs["Fac"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])

    set_bsdf_input(bsdf, "Metallic", 0.52)
    set_bsdf_input(bsdf, "Specular IOR Level", 0.52)
    mats["crt_silver"] = mat

    # 9. Matte dark charcoal molded plastic (inner screen bezel, rear cabinet, rubber feet, cables)
    mat, nt, bsdf, _ = create_material("Mat_CRT_Charcoal")
    tc = nt.nodes.new("ShaderNodeTexCoord")
    stipple = nt.nodes.new("ShaderNodeTexNoise")
    stipple.inputs["Scale"].default_value = 260.0
    stipple.inputs["Detail"].default_value = 6.0
    nt.links.new(tc.outputs["Object"], stipple.inputs["Vector"])
    set_bsdf_input(bsdf, "Base Color", (0.040, 0.042, 0.048, 1.0))
    set_bsdf_input(bsdf, "Roughness", 0.56)
    set_bsdf_input(bsdf, "Specular IOR Level", 0.34)
    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.055
    bump.inputs["Distance"].default_value = 0.0008
    nt.links.new(stipple.outputs["Fac"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    mats["crt_charcoal"] = mat

    # 10. CRT Glass Preview / Emission / Holdout / Transparent Reflection
    mat_prev, nt_p, bsdf_p, out_p = create_material("Mat_Screen_Preview")
    nt_p.nodes.remove(bsdf_p)
    tc_p = nt_p.nodes.new("ShaderNodeTexCoord")
    sep_p = nt_p.nodes.new("ShaderNodeSeparateXYZ")
    nt_p.links.new(tc_p.outputs["Generated"], sep_p.inputs["Vector"])
    ramp_p = nt_p.nodes.new("ShaderNodeValToRGB")
    ramp_p.color_ramp.elements[0].position = 0.1
    ramp_p.color_ramp.elements[0].color = (0.14, 0.22, 0.34, 1.0)
    ramp_p.color_ramp.elements[1].position = 0.9
    ramp_p.color_ramp.elements[1].color = (0.48, 0.34, 0.42, 1.0)
    nt_p.links.new(sep_p.outputs["Z"], ramp_p.inputs["Fac"])
    em_p = nt_p.nodes.new("ShaderNodeEmission")
    em_p.inputs["Strength"].default_value = 2.8
    nt_p.links.new(ramp_p.outputs["Color"], em_p.inputs["Color"])
    nt_p.links.new(em_p.outputs["Emission"], out_p.inputs["Surface"])
    mats["screen_preview"] = mat_prev

    mat_emit, nt_e, bsdf_e, out_e = create_material("Mat_Screen_WhiteEmit")
    nt_e.nodes.remove(bsdf_e)
    em_e = nt_e.nodes.new("ShaderNodeEmission")
    em_e.inputs["Color"].default_value = (1.0, 1.0, 1.0, 1.0)
    em_e.inputs["Strength"].default_value = 9.0
    nt_e.links.new(em_e.outputs["Emission"], out_e.inputs["Surface"])
    mats["screen_emit"] = mat_emit

    mat_hold, nt_h, bsdf_h, out_h = create_material("Mat_Screen_Holdout")
    nt_h.nodes.remove(bsdf_h)
    hold = nt_h.nodes.new("ShaderNodeHoldout")
    nt_h.links.new(hold.outputs["Holdout"], out_h.inputs["Surface"])
    mats["screen_holdout"] = mat_hold

    mat_gl, nt_g, bsdf_g, out_g = create_material("Mat_Screen_GlassReflect")
    nt_g.nodes.remove(bsdf_g)
    transp = nt_g.nodes.new("ShaderNodeBsdfTransparent")
    gloss = nt_g.nodes.new("ShaderNodeBsdfGlossy")
    gloss.inputs["Color"].default_value = (0.94, 0.96, 1.0, 1.0)
    gloss.inputs["Roughness"].default_value = 0.045
    lw = nt_g.nodes.new("ShaderNodeLayerWeight")
    lw.inputs["Blend"].default_value = 0.22
    ramp = nt_g.nodes.new("ShaderNodeValToRGB")
    ramp.color_ramp.elements[0].position = 0.0
    ramp.color_ramp.elements[0].color = (0.045, 0.045, 0.045, 1.0)
    ramp.color_ramp.elements[1].position = 0.85
    ramp.color_ramp.elements[1].color = (0.28, 0.28, 0.28, 1.0)
    nt_g.links.new(lw.outputs["Facing"], ramp.inputs["Fac"])
    mix_sh = nt_g.nodes.new("ShaderNodeMixShader")
    nt_g.links.new(ramp.outputs["Color"], mix_sh.inputs["Fac"])
    nt_g.links.new(transp.outputs["BSDF"], mix_sh.inputs[1])
    nt_g.links.new(gloss.outputs["BSDF"], mix_sh.inputs[2])
    nt_g.links.new(mix_sh.outputs["Shader"], out_g.inputs["Surface"])
    mats["screen_glass"] = mat_gl

    # 11. Hero & Stack VHS Cardboard Slipcases
    def make_cardboard(name, col_a, col_b):
        mat, nt, bsdf, _ = create_material(name)
        tc = nt.nodes.new("ShaderNodeTexCoord")
        n_fine = nt.nodes.new("ShaderNodeTexNoise")
        n_fine.inputs["Scale"].default_value = 180.0
        n_fine.inputs["Detail"].default_value = 8.0
        nt.links.new(tc.outputs["Object"], n_fine.inputs["Vector"])
        n_broad = nt.nodes.new("ShaderNodeTexNoise")
        n_broad.inputs["Scale"].default_value = 14.0
        n_broad.inputs["Detail"].default_value = 4.0
        nt.links.new(tc.outputs["Object"], n_broad.inputs["Vector"])
        ao = nt.nodes.new("ShaderNodeAmbientOcclusion")
        ao.samples = 8
        ao.inputs["Distance"].default_value = 0.025
        mc = nt.nodes.new("ShaderNodeMix")
        mc.data_type = "RGBA"
        mc.inputs["A"].default_value = col_a
        mc.inputs["B"].default_value = col_b
        nt.links.new(n_broad.outputs["Fac"], mc.inputs["Factor"])
        ma = nt.nodes.new("ShaderNodeMix")
        ma.data_type = "RGBA"
        ma.blend_type = "MULTIPLY"
        ma.inputs["Factor"].default_value = 0.50
        nt.links.new(mc.outputs["Result"], ma.inputs["A"])
        nt.links.new(ao.outputs["Color"], ma.inputs["B"])
        nt.links.new(ma.outputs["Result"], bsdf.inputs["Base Color"])
        set_bsdf_input(bsdf, "Roughness", 0.82)
        set_bsdf_input(bsdf, "Specular IOR Level", 0.18)
        bump = nt.nodes.new("ShaderNodeBump")
        bump.inputs["Strength"].default_value = 0.14
        bump.inputs["Distance"].default_value = 0.001
        nt.links.new(n_fine.outputs["Fac"], bump.inputs["Height"])
        nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
        return mat

    mats["vhs_hero"] = make_cardboard(
        "Mat_VHS_Hero_Cardboard",
        (0.064, 0.062, 0.072, 1.0),
        (0.125, 0.122, 0.138, 1.0),
    )
    mats["vhs_oxblood"] = make_cardboard(
        "Mat_VHS_Oxblood",
        (0.085, 0.022, 0.026, 1.0),
        (0.145, 0.038, 0.044, 1.0),
    )
    mats["vhs_navy"] = make_cardboard(
        "Mat_VHS_Navy",
        (0.026, 0.038, 0.068, 1.0),
        (0.052, 0.068, 0.112, 1.0),
    )
    mats["vhs_cassette"] = create_material("Mat_VHS_Cassette_Plastic")[0]
    for n in mats["vhs_cassette"].node_tree.nodes:
        if n.type == "BSDF_PRINCIPLED":
            set_bsdf_input(n, "Base Color", (0.012, 0.012, 0.015, 1.0))
            set_bsdf_input(n, "Roughness", 0.50)
            set_bsdf_input(n, "Specular IOR Level", 0.36)

    # 12. Headphones leatherette, brushed steel, ceramic mug, cork, wall artwork & mat
    mat, _, bsdf, _ = create_material("Mat_Leatherette")
    set_bsdf_input(bsdf, "Base Color", (0.026, 0.025, 0.030, 1.0))
    set_bsdf_input(bsdf, "Roughness", 0.42)
    set_bsdf_input(bsdf, "Specular IOR Level", 0.45)
    mats["leather"] = mat

    mat, _, bsdf, _ = create_material("Mat_Headphone_Steel")
    set_bsdf_input(bsdf, "Base Color", (0.42, 0.43, 0.46, 1.0))
    set_bsdf_input(bsdf, "Metallic", 0.92)
    set_bsdf_input(bsdf, "Roughness", 0.24)
    mats["steel"] = mat

    mat, _, bsdf, _ = create_material("Mat_Ceramic_Mug")
    set_bsdf_input(bsdf, "Base Color", (0.075, 0.072, 0.070, 1.0))
    set_bsdf_input(bsdf, "Roughness", 0.22)
    set_bsdf_input(bsdf, "Coat Weight", 0.38)
    set_bsdf_input(bsdf, "Coat Roughness", 0.14)
    mats["ceramic"] = mat

    mat, nt, bsdf, _ = create_material("Mat_Cork")
    tc = nt.nodes.new("ShaderNodeTexCoord")
    vor = nt.nodes.new("ShaderNodeTexVoronoi")
    vor.inputs["Scale"].default_value = 95.0
    nt.links.new(tc.outputs["Object"], vor.inputs["Vector"])
    cm = nt.nodes.new("ShaderNodeMix")
    cm.data_type = "RGBA"
    cm.inputs["A"].default_value = (0.095, 0.064, 0.036, 1.0)
    cm.inputs["B"].default_value = (0.155, 0.108, 0.062, 1.0)
    nt.links.new(vor.outputs["Distance"], cm.inputs["Factor"])
    nt.links.new(cm.outputs["Result"], bsdf.inputs["Base Color"])
    set_bsdf_input(bsdf, "Roughness", 0.90)
    mats["cork"] = mat

    # Museum mat + minimalist geometric monochrome print
    mat, _, bsdf, _ = create_material("Mat_Frame_Matboard")
    set_bsdf_input(bsdf, "Base Color", (0.14, 0.138, 0.132, 1.0))
    set_bsdf_input(bsdf, "Roughness", 0.85)
    mats["matboard"] = mat

    mat, nt, bsdf, _ = create_material("Mat_Framed_Print")
    tc = nt.nodes.new("ShaderNodeTexCoord")
    sep = nt.nodes.new("ShaderNodeSeparateXYZ")
    nt.links.new(tc.outputs["Generated"], sep.inputs["Vector"])
    ramp = nt.nodes.new("ShaderNodeValToRGB")
    ramp.color_ramp.elements[0].position = 0.25
    ramp.color_ramp.elements[0].color = (0.025, 0.028, 0.036, 1.0)
    ramp.color_ramp.elements[1].position = 0.72
    ramp.color_ramp.elements[1].color = (0.088, 0.092, 0.105, 1.0)
    nt.links.new(sep.outputs["Z"], ramp.inputs["Fac"])
    nt.links.new(ramp.outputs["Color"], bsdf.inputs["Base Color"])
    set_bsdf_input(bsdf, "Roughness", 0.55)
    mats["framed_art"] = mat

    mat, _, bsdf, _ = create_material("Mat_Crown_ShadowCatcher")
    set_bsdf_input(bsdf, "Base Color", (0.30, 0.30, 0.32, 1.0))
    set_bsdf_input(bsdf, "Roughness", 0.68)
    mats["catcher"] = mat

    return mats


# ---------------------------------------------------------------------------
# Room Architecture, Window & Billowing Closed Curtains
# ---------------------------------------------------------------------------

def build_architecture_and_desk(mats):
    col_arch = get_or_create_collection("Room_Architecture")
    col_desk = get_or_create_collection("Room_Desk")
    col_curt = get_or_create_collection("Room_Curtains")

    # Desk tabletop at Z = [-0.038, 0.000]
    mesh = bpy.data.meshes.new("Desk_Top_Mesh")
    desk = bpy.data.objects.new("Desk_Top", mesh)
    link_to_collection(desk, col_desk)
    bm = bmesh.new()
    bmesh.ops.create_cube(bm, size=1.0)
    for v in bm.verts:
        v.co.x *= 2.40
        v.co.y = (v.co.y + 0.5) * 0.94 - 0.46  # Y in [-0.46, +0.48]
        v.co.z = (v.co.z - 0.5) * 0.038       # Z in [-0.038, 0.000]
    bmesh.ops.bevel(bm, geom=bm.edges[:], offset=0.004, segments=3, affect="EDGES", clamp_overlap=True)
    bm.to_mesh(mesh)
    bm.free()
    shade_smooth(desk, angle_deg=42.0)
    desk.data.materials.append(mats["walnut"])

    # Desk apron
    mesh_ap = bpy.data.meshes.new("Desk_Apron_Mesh")
    apron = bpy.data.objects.new("Desk_Apron", mesh_ap)
    link_to_collection(apron, col_desk)
    bm = bmesh.new()
    bmesh.ops.create_cube(bm, size=1.0)
    for v in bm.verts:
        v.co.x *= 2.24
        v.co.y = (v.co.y + 0.5) * 0.80 - 0.42
        v.co.z = (v.co.z - 0.5) * 0.11 - 0.038
    bm.to_mesh(mesh_ap)
    bm.free()
    apron.data.materials.append(mats["walnut"])

    # Recessed bedroom window placed so BOTH left & right closed curtain panels + center seam frame clearly on left ~40%
    # Window opening X in [-0.94, -0.14], seam centered at X = -0.53
    win_x0, win_x1 = -0.94, -0.14
    curtain_seam_x = -0.53

    def add_box_slab(name, x0, x1, y0, y1, z0, z1, mat, col_target=col_arch):
        m = bpy.data.meshes.new(name + "_Mesh")
        o = bpy.data.objects.new(name, m)
        link_to_collection(o, col_target)
        bm = bmesh.new()
        bmesh.ops.create_cube(bm, size=1.0)
        for v in bm.verts:
            v.co.x = (x0 + x1) * 0.5 + v.co.x * (x1 - x0)
            v.co.y = (y0 + y1) * 0.5 + v.co.y * (y1 - y0)
            v.co.z = (z0 + z1) * 0.5 + v.co.z * (z1 - z0)
        bm.to_mesh(m)
        bm.free()
        o.data.materials.append(mat)
        return o

    # Back wall around window opening
    add_box_slab("Wall_Right", win_x1, 1.50, 0.48, 0.64, -0.60, 1.45, mats["wall"])
    add_box_slab("Wall_LeftStrip", -1.35, win_x0, 0.48, 0.64, -0.60, 1.45, mats["wall"])
    add_box_slab("Wall_AboveWindow", win_x0, win_x1, 0.48, 0.64, 0.88, 1.45, mats["wall"])
    add_box_slab("Wall_BelowWindow", win_x0, win_x1, 0.48, 0.64, -0.60, 0.05, mats["wall"])
    add_box_slab("Wall_LeftReturn", -1.38, -1.20, -0.75, 0.64, -0.60, 1.45, mats["wall"])
    add_box_slab("Wall_SideRight", 1.30, 1.50, -0.75, 0.64, -0.60, 1.45, mats["wall"])

    # Window casing trim, recessed deeper than curtain folds (`y0 = 0.455`) so cloth pleats never intersect sill
    add_box_slab("Window_Sill", win_x0 - 0.03, win_x1 + 0.03, 0.455, 0.64, 0.025, 0.055, mats["trim"])
    add_box_slab("Window_Trim_Right", win_x1 - 0.015, win_x1 + 0.035, 0.465, 0.485, 0.055, 0.91, mats["trim"])
    add_box_slab("Window_Trim_Left", win_x0 - 0.035, win_x0 + 0.015, 0.465, 0.485, 0.055, 0.91, mats["trim"])
    add_box_slab("Window_Trim_Top", win_x0 - 0.035, win_x1 + 0.035, 0.465, 0.485, 0.875, 0.92, mats["trim"])
    add_box_slab("Window_Mullion_V", curtain_seam_x - 0.014, curtain_seam_x + 0.014, 0.56, 0.595, 0.055, 0.88, mats["trim"])
    add_box_slab("Window_Mullion_H", win_x0, win_x1, 0.56, 0.595, 0.46, 0.488, mats["trim"])
    add_box_slab("Window_Glass", win_x0 + 0.01, win_x1 - 0.01, 0.575, 0.582, 0.055, 0.875, mats["window_glass"])

    add_box_slab("Night_Sky_Backdrop", -1.65, 0.45, 1.38, 1.40, -0.30, 1.40, mats["night_sky"])

    # Curtain rod positioned so rod, finials, and rings are visibly framed above the curtains (`Z = 0.72`)
    rod_z = 0.725
    rod_y = 0.405
    bpy.ops.mesh.primitive_cylinder_add(vertices=20, radius=0.010, depth=0.98, location=(curtain_seam_x, rod_y, rod_z), rotation=(0.0, math.pi * 0.5, 0.0))
    rod = bpy.context.active_object
    rod.name = "Curtain_Rod"
    link_to_collection(rod, col_curt)
    shade_smooth(rod)
    rod.data.materials.append(mats["iron"])

    for idx, fx in enumerate((curtain_seam_x - 0.50, curtain_seam_x + 0.50)):
        bpy.ops.mesh.primitive_uv_sphere_add(segments=16, ring_count=12, radius=0.017, location=(fx, rod_y, rod_z))
        fin = bpy.context.active_object
        fin.name = f"Curtain_Finial_{idx}"
        link_to_collection(fin, col_curt)
        shade_smooth(fin)
        fin.data.materials.append(mats["iron"])

    for idx, bx in enumerate((win_x0 - 0.01, win_x1 + 0.01)):
        add_box_slab(f"Curtain_Bracket_{idx}", bx - 0.009, bx + 0.009, rod_y, 0.48, rod_z - 0.009, rod_z + 0.009, mats["iron"], col_target=col_curt)

    # Left & Right Closed Curtain Panels cleared forward of Window_Sill (y = 0.392)
    ring_idx = 0
    for side, x_start, x_end, gap_sign in (
        ("Left", win_x0 - 0.04, curtain_seam_x - 0.011, -1.0),
        ("Right", curtain_seam_x + 0.011, win_x1 + 0.03, 1.0),
    ):
        nx, nz = 56, 44
        m = bpy.data.meshes.new(f"Curtain_{side}_Mesh")
        c_obj = bpy.data.objects.new(f"Curtain_{side}", m)
        link_to_collection(c_obj, col_curt)

        bm = bmesh.new()
        grid = []
        span_x = x_end - x_start
        z_bot, z_top = -0.01, rod_z - 0.014
        for iz in range(nz + 1):
            v_z = iz / nz
            z = z_bot + v_z * (z_top - z_bot)
            row = []
            for ix in range(nx + 1):
                u_x = ix / nx
                x = x_start + u_x * span_x
                seam_proximity = u_x if side == "Left" else (1.0 - u_x)

                # Rich pinched drapery pleats flowing cleanly down to behind desk
                pleat_freq = 7.0 * math.pi
                fold_depth = 0.018 + 0.013 * (1.0 - v_z)
                fold_phase = u_x * pleat_freq + 0.40 * math.sin(v_z * 2.5 + u_x * 3.1)
                y_fold = fold_depth * math.sin(fold_phase)
                if v_z > 0.85:
                    pinch = (v_z - 0.85) / 0.15
                    y_fold *= (1.0 - 0.28 * pinch)

                # Gentle breeze belly blowing forward into the room near the center seam
                hang = math.sin((1.0 - v_z) * math.pi * 0.86)
                billow = -0.044 * hang * (0.35 + 0.65 * seam_proximity)
                seam_flutter = 0.012 * (seam_proximity ** 3) * math.sin(v_z * 5.0 + 0.6) * gap_sign

                y = 0.388 + y_fold + billow
                x_adj = x + seam_flutter + 0.005 * math.cos(fold_phase) * (1.0 - v_z)
                row.append(bm.verts.new((x_adj, y, z)))
            grid.append(row)

        for iz in range(nz):
            for ix in range(nx):
                bm.faces.new((grid[iz][ix], grid[iz][ix + 1], grid[iz + 1][ix + 1], grid[iz + 1][ix]))
        bm.to_mesh(m)
        bm.free()

        sol = c_obj.modifiers.new("FabricThickness", "SOLIDIFY")
        sol.thickness = 0.0032
        sol.offset = 0.0
        bpy.context.view_layer.objects.active = c_obj
        bpy.ops.object.modifier_apply(modifier=sol.name)
        shade_smooth(c_obj)
        c_obj.data.materials.append(mats["curtain"])

        for ir in range(7):
            rx = x_start + (ir + 0.3) / 7.0 * span_x
            bpy.ops.mesh.primitive_torus_add(
                major_radius=0.0145,
                minor_radius=0.0020,
                location=(rx, rod_y, rod_z - 0.002),
                rotation=(0.0, math.pi * 0.5, 0.0),
            )
            ring = bpy.context.active_object
            ring.name = f"Curtain_Ring_{ring_idx}"
            ring_idx += 1
            link_to_collection(ring, col_curt)
            shade_smooth(ring)
            ring.data.materials.append(mats["iron"])

    return curtain_seam_x


# ---------------------------------------------------------------------------
# Hero Late-90s Silver CRT TV/VCR Combo + Curved Glass + Cables + Landmarks
# ---------------------------------------------------------------------------

def crown_height_offset(local_x, local_y, half_w, half_d):
    """Smooth gently bowed late-90s Magnavox top crown."""
    ux = max(-1.0, min(1.0, local_x / half_w))
    uy = max(-1.0, min(1.0, local_y / half_d))
    return 0.0085 * (1.0 - 0.88 * ux * ux) - 0.0025 * (uy * uy)


def crt_surface_bulge_y(u, v):
    """Convex spherical-like CRT tube glass bulge in local -Y toward viewer."""
    return -0.0135 * max(0.0, 1.0 - 0.82 * u * u) * max(0.0, 1.0 - 0.82 * v * v)


def build_hero_crt(mats):
    col = get_or_create_collection("Hero_CRT")

    # Root rig seated on desk at Z = 0.0, shifted nicely right so left curtains & center seam stay wide open
    rig = make_empty("CRT_Rig", Vector((0.115, 0.045, 0.0)), col)
    rig.rotation_euler = Euler((0.0, 0.0, math.radians(-4.5)), "XYZ")

    tv_w = 0.416
    hw = tv_w * 0.5
    feet_h = 0.006
    z_bot = feet_h
    z_top = 0.412
    bezel_y0 = -0.048
    bezel_y1 = 0.026

    # 4:3 CRT tube aperture
    scr_w = 0.298
    scr_h = 0.224
    scr_zc = 0.268

    # 1. Rubber feet grounded cleanly at front corners & rear corners
    for idx, (fx, fy) in enumerate(((-0.16, -0.025), (0.16, -0.025), (-0.15, 0.19), (0.15, 0.19))):
        bpy.ops.mesh.primitive_cylinder_add(vertices=18, radius=0.017, depth=feet_h)
        ft = bpy.context.active_object
        ft.name = f"CRT_Foot_{idx}"
        ft.parent = rig
        ft.location = (fx, fy, feet_h * 0.5)
        link_to_collection(ft, col)
        shade_smooth(ft, angle_deg=45.0)
        ft.data.materials.append(mats["crt_charcoal"])

    # 2. Taut, Crisp Brushed-Silver Front Fascia (`CRT_FrontShell`) with higher-order rounded square corners
    m_shell = bpy.data.meshes.new("CRT_FrontShell_Mesh")
    shell = bpy.data.objects.new("CRT_FrontShell", m_shell)
    shell.parent = rig
    link_to_collection(shell, col)

    bm = bmesh.new()
    n_seg = 88
    outer_front = []
    outer_back = []
    inner_front = []
    inner_lip = []

    def superellipse_pt(t_rad, hx, hz, power):
        c = math.cos(t_rad)
        s = math.sin(t_rad)
        ax, az = abs(c), abs(s)
        scale = (ax ** power + az ** power) ** (-1.0 / power)
        return c * scale * hx, s * scale * hz

    for i in range(n_seg):
        ang = (i / n_seg) * 2.0 * math.pi
        # Sleek late-90s Magnavox corners (power = 16 -> flat vertical walls with tight corner radii!)
        ox, oz = superellipse_pt(ang, hw, (z_top - z_bot) * 0.5, power=16.0)
        oz += (z_top + z_bot) * 0.5
        top_w = max(0.0, (oz - scr_zc) / (z_top - scr_zc))
        if top_w > 0.25:
            oz += crown_height_offset(ox, 0.0, hw, 0.05) * (top_w ** 1.6)
        # Subtle outward gentle fascia curve
        y_f = bezel_y0 - 0.004 * max(0.0, 1.0 - (ox / hw) ** 2)
        outer_front.append(bm.verts.new((ox, y_f, oz)))
        outer_back.append(bm.verts.new((ox * 0.992, bezel_y1, oz - 0.002 * top_w)))

        # Crisp 4:3 CRT screen cutout (power = 18)
        ix, iz_rel = superellipse_pt(ang, scr_w * 0.5, scr_h * 0.5, power=18.0)
        iz = scr_zc + iz_rel
        inner_front.append(bm.verts.new((ix * 1.042, bezel_y0 - 0.002 * (1.0 - (ix / hw) ** 2), iz)))
        inner_lip.append(bm.verts.new((ix * 0.994, bezel_y0 + 0.020, iz)))

    for i in range(n_seg):
        j = (i + 1) % n_seg
        bm.faces.new((outer_front[i], outer_front[j], inner_front[j], inner_front[i]))
        bm.faces.new((inner_front[i], inner_front[j], inner_lip[j], inner_lip[i]))
        bm.faces.new((outer_back[i], outer_back[j], outer_front[j], outer_front[i]))

    bm.to_mesh(m_shell)
    bm.free()

    bmesh_bev = bmesh.new()
    bmesh_bev.from_mesh(m_shell)
    sharp_edges = [
        e for e in bmesh_bev.edges
        if len(e.link_faces) == 2 and e.calc_face_angle(0.0) > math.radians(32.0)
    ]
    if sharp_edges:
        bmesh.ops.bevel(bmesh_bev, geom=sharp_edges, offset=0.0032, segments=3, affect="EDGES", clamp_overlap=True)
    bmesh_bev.to_mesh(m_shell)
    bmesh_bev.free()
    # EdgeSplit at 32 deg ensures crisp flat/taut machined silver bezel faces with ZERO pillow shading!
    shade_smooth(shell, angle_deg=32.0)
    shell.data.materials.append(mats["crt_silver"])

    # 3. Dark charcoal inner tube surround
    m_in = bpy.data.meshes.new("CRT_InnerBezel_Mesh")
    in_bez = bpy.data.objects.new("CRT_InnerBezel", m_in)
    in_bez.parent = rig
    link_to_collection(in_bez, col)
    bm = bmesh.new()
    r_front, r_back = [], []
    for i in range(n_seg):
        ang = (i / n_seg) * 2.0 * math.pi
        ix, iz_rel = superellipse_pt(ang, scr_w * 0.5, scr_h * 0.5, power=18.0)
        r_front.append(bm.verts.new((ix * 0.996, bezel_y0 + 0.019, scr_zc + iz_rel)))
        r_back.append(bm.verts.new((ix * 0.960, bezel_y0 + 0.028, scr_zc + iz_rel * 0.978)))
    for i in range(n_seg):
        j = (i + 1) % n_seg
        bm.faces.new((r_front[i], r_front[j], r_back[j], r_back[i]))
    bm.to_mesh(m_in)
    bm.free()
    shade_smooth(in_bez, angle_deg=45.0)
    in_bez.data.materials.append(mats["crt_charcoal"])

    # 4. Integrated Lower VCR Deck Details
    def add_crt_box(name, cx, cy, cz, sx, sy, sz, mat, bevel=0.0012):
        m = bpy.data.meshes.new(name + "_Mesh")
        o = bpy.data.objects.new(name, m)
        o.parent = rig
        link_to_collection(o, col)
        bm = bmesh.new()
        bmesh.ops.create_cube(bm, size=1.0)
        for v in bm.verts:
            v.co.x = cx + v.co.x * sx
            v.co.y = cy + v.co.y * sy
            v.co.z = cz + v.co.z * sz
        if bevel > 0.0:
            bmesh.ops.bevel(bm, geom=bm.edges[:], offset=bevel, segments=2, affect="EDGES", clamp_overlap=True)
        bm.to_mesh(m)
        bm.free()
        shade_smooth(o, angle_deg=40.0)
        o.data.materials.append(mat)
        return o

    add_crt_box("CRT_VCR_PartingSeam", 0.0, bezel_y0 - 0.001, 0.136, 0.402, 0.003, 0.0014, mats["crt_charcoal"], bevel=0.0003)
    add_crt_box("CRT_VCR_CassetteBay", 0.0, bezel_y0 - 0.0012, 0.088, 0.210, 0.006, 0.027, mats["crt_charcoal"], bevel=0.0007)
    add_crt_box("CRT_VCR_DoorFlap", 0.0, bezel_y0 - 0.0036, 0.088, 0.205, 0.0042, 0.0235, mats["crt_silver"], bevel=0.0010)
    add_crt_box("CRT_VCR_DoorSlit", 0.0, bezel_y0 - 0.0056, 0.088, 0.196, 0.0018, 0.0012, mats["crt_charcoal"], bevel=0.0002)

    for side_x in (-0.164, 0.164):
        for gi in range(5):
            gz = 0.030 + gi * 0.0072
            add_crt_box(f"CRT_SpeakerSlot_{side_x:.2f}_{gi}", side_x, bezel_y0 - 0.0016, gz, 0.036, 0.004, 0.0014, mats["crt_charcoal"], bevel=0.0003)

    # 5. Convex Curved Glass CRT Tube (`CRT_Screen_Glass`)
    m_scr = bpy.data.meshes.new("CRT_Screen_Glass_Mesh")
    scr = bpy.data.objects.new("CRT_Screen_Glass", m_scr)
    scr.parent = rig
    link_to_collection(scr, col)
    bm = bmesh.new()
    nx, nz = 32, 24
    sgrid = []
    for iz in range(nz + 1):
        v = (iz / nz) * 2.0 - 1.0
        row = []
        for ix in range(nx + 1):
            u = (ix / nx) * 2.0 - 1.0
            x = u * (scr_w * 0.5)
            z = scr_zc + v * (scr_h * 0.5)
            y = (bezel_y0 + 0.025) + crt_surface_bulge_y(u, v)
            row.append(bm.verts.new((x, y, z)))
        sgrid.append(row)
    for iz in range(nz):
        for ix in range(nx):
            bm.faces.new((sgrid[iz][ix], sgrid[iz][ix + 1], sgrid[iz + 1][ix + 1], sgrid[iz + 1][ix]))
    bm.to_mesh(m_scr)
    bm.free()
    shade_smooth(scr)
    scr.data.materials.append(mats["screen_preview"])

    # 6. Stepped Gunmetal Rear Tube Housing + Cooling Vents
    m_rear = bpy.data.meshes.new("CRT_RearHousing_Mesh")
    rear = bpy.data.objects.new("CRT_RearHousing", m_rear)
    rear.parent = rig
    link_to_collection(rear, col)
    bm = bmesh.new()
    y_slices = [
        (bezel_y1 - 0.002, 0.990, 0.008, z_top - 0.002),
        (0.115, 0.960, 0.010, z_top - 0.012),
        (0.210, 0.880, 0.014, z_top - 0.038),
        (0.272, 0.680, 0.072, z_top - 0.072),
        (0.322, 0.520, 0.110, z_top - 0.102),
    ]
    rings = []
    for y_pos, sx_f, zb_s, zt_s in y_slices:
        zc_s = (zb_s + zt_s) * 0.5
        hz_s = (zt_s - zb_s) * 0.5
        hx_s = hw * sx_f
        ring = []
        for i in range(n_seg):
            ang = (i / n_seg) * 2.0 * math.pi
            rx, rz_rel = superellipse_pt(ang, hx_s, hz_s, power=14.0)
            rz = zc_s + rz_rel
            if rz > scr_zc and y_pos < 0.12:
                rz += crown_height_offset(rx, y_pos, hw, 0.12) * 0.6
            ring.append(bm.verts.new((rx, y_pos, rz)))
        rings.append(ring)
    for k in range(len(rings) - 1):
        r0, r1 = rings[k], rings[k + 1]
        for i in range(n_seg):
            j = (i + 1) % n_seg
            bm.faces.new((r0[i], r0[j], r1[j], r1[i]))
    bm.faces.new(rings[-1][::-1])
    bm.to_mesh(m_rear)
    bm.free()
    bmesh_bev = bmesh.new()
    bmesh_bev.from_mesh(m_rear)
    bmesh.ops.bevel(bmesh_bev, geom=[e for e in bmesh_bev.edges if e.calc_face_angle(0.0) > math.radians(32)], offset=0.0035, segments=2, affect="EDGES", clamp_overlap=True)
    bmesh_bev.to_mesh(m_rear)
    bmesh_bev.free()
    shade_smooth(rear, angle_deg=38.0)
    rear.data.materials.append(mats["crt_charcoal"])

    for vi in range(11):
        vz = 0.155 + vi * 0.017
        add_crt_box(f"CRT_Vent_Left_{vi}", -hw * 0.96, 0.116, vz, 0.010, 0.068, 0.0052, mats["crt_charcoal"], bevel=0.0007)
        add_crt_box(f"CRT_Vent_Slit_{vi}", -hw * 0.967, 0.116, vz + 0.004, 0.005, 0.060, 0.0020, mats["iron"], bevel=0.0003)

    # 7. Cables behind TV dropping off the desk
    def add_cable(name, points, radius, mat):
        curve = bpy.data.curves.new(name + "_Curve", type="CURVE")
        curve.dimensions = "3D"
        curve.bevel_depth = radius
        curve.bevel_resolution = 4
        spline = curve.splines.new("NURBS")
        spline.points.add(len(points) - 1)
        for idx, pt in enumerate(points):
            spline.points[idx].co = (pt[0], pt[1], pt[2], 1.0)
        spline.use_endpoint_u = True
        obj = bpy.data.objects.new(name, curve)
        obj.parent = rig
        link_to_collection(obj, col)
        obj.data.materials.append(mat)
        return obj

    add_cable("CRT_PowerCable", [(-0.08, 0.30, 0.14), (-0.11, 0.38, 0.04), (-0.18, 0.43, 0.006), (-0.24, 0.47, -0.05)], 0.0042, mats["crt_charcoal"])
    add_cable("CRT_AV_Cable", [(0.05, 0.28, 0.10), (0.09, 0.39, 0.012), (0.14, 0.45, 0.004), (0.18, 0.47, -0.05)], 0.0028, mats["crt_charcoal"])

    # 8. Landmarks for Exact Geometry Export
    make_empty("LM_Screen_TL", Vector((-scr_w * 0.486, bezel_y0 + 0.016, scr_zc + scr_h * 0.484)), col, parent=rig)
    make_empty("LM_Screen_TR", Vector((scr_w * 0.486, bezel_y0 + 0.016, scr_zc + scr_h * 0.484)), col, parent=rig)
    make_empty("LM_Screen_BR", Vector((scr_w * 0.486, bezel_y0 + 0.016, scr_zc - scr_h * 0.484)), col, parent=rig)
    make_empty("LM_Screen_BL", Vector((-scr_w * 0.486, bezel_y0 + 0.016, scr_zc - scr_h * 0.484)), col, parent=rig)

    make_empty("LM_Fascia_TL", Vector((-0.128, bezel_y0 - 0.004, 0.130)), col, parent=rig)
    make_empty("LM_Fascia_TR", Vector((0.128, bezel_y0 - 0.004, 0.130)), col, parent=rig)
    make_empty("LM_Fascia_BR", Vector((0.128, bezel_y0 - 0.004, 0.024)), col, parent=rig)
    make_empty("LM_Fascia_BL", Vector((-0.128, bezel_y0 - 0.004, 0.024)), col, parent=rig)

    return rig, shell, scr


# ---------------------------------------------------------------------------
# Hero 3D VHS Slipcase Seated on TV Crown + Curved Crown Shadow Catcher
# ---------------------------------------------------------------------------

def create_vhs_unit(name_prefix, col, mat_sleeve, mat_cassette, w=0.190, d=0.104, h=0.0265, t=0.0017):
    """Build a single hollow open-left VHS slipcase + inner ribbed plastic cassette (Z in [0..h])."""
    rig = make_empty(f"{name_prefix}_Rig", Vector((0.0, 0.0, 0.0)), col)

    m_sl = bpy.data.meshes.new(f"{name_prefix}_Sleeve_Mesh")
    sl = bpy.data.objects.new(f"{name_prefix}_Sleeve", m_sl)
    sl.parent = rig
    link_to_collection(sl, col)

    bm = bmesh.new()
    res = bmesh.ops.create_cube(bm, size=1.0)
    for v in res["verts"]:
        v.co.x *= w
        v.co.y *= d
        v.co.z = (v.co.z + 0.5) * h
    bm.faces.ensure_lookup_table()
    left_faces = [f for f in bm.faces if f.calc_center_median().x < -w * 0.45]
    bmesh.ops.delete(bm, geom=left_faces, context="FACES")
    bm.to_mesh(m_sl)
    bm.free()

    sol = sl.modifiers.new("CardboardThickness", "SOLIDIFY")
    sol.thickness = t
    sol.offset = -1.0
    bpy.context.view_layer.objects.active = sl
    bpy.ops.object.modifier_apply(modifier=sol.name)

    bev = sl.modifiers.new("CardboardBevel", "BEVEL")
    bev.width = 0.0008
    bev.segments = 2
    bev.limit_method = "ANGLE"
    bev.angle_limit = math.radians(40)
    bpy.ops.object.modifier_apply(modifier=bev.name)
    sl.data.materials.append(mat_sleeve)

    # Inner black plastic VHS cassette protruding subtly (~2mm recessed) at left open mouth
    m_cs = bpy.data.meshes.new(f"{name_prefix}_Cassette_Mesh")
    cs = bpy.data.objects.new(f"{name_prefix}_Cassette", m_cs)
    cs.parent = rig
    link_to_collection(cs, col)

    bm = bmesh.new()
    res = bmesh.ops.create_cube(bm, size=1.0)
    x0, x1 = -w * 0.5 + 0.0020, w * 0.5 - t - 0.0015
    y0, y1 = -d * 0.5 + t + 0.0012, d * 0.5 - t - 0.0012
    z0, z1 = t + 0.0008, h - t - 0.0008
    for v in res["verts"]:
        v.co.x = (x0 + x1) * 0.5 + v.co.x * (x1 - x0)
        v.co.y = (y0 + y1) * 0.5 + v.co.y * (y1 - y0)
        v.co.z = (z0 + z1) * 0.5 + v.co.z * (z1 - z0)
    bmesh.ops.bevel(bm, geom=bm.edges[:], offset=0.0006, segments=1, affect="EDGES", clamp_overlap=True)
    bm.to_mesh(m_cs)
    bm.free()
    cs.data.materials.append(mat_cassette)
    return rig, sl, cs


def build_hero_vhs(mats, crt_rig):
    col = get_or_create_collection("Hero_VHS")
    w, d, h = 0.190, 0.104, 0.0265
    crown_z = 0.412 + crown_height_offset(0.0, 0.0, 0.208, 0.05)

    vhs_rig, sleeve, cassette = create_vhs_unit("Hero_VHS", col, mats["vhs_hero"], mats["vhs_cassette"], w=w, d=d, h=h)
    vhs_rig.parent = crt_rig
    vhs_rig.location = Vector((-0.004, 0.012, crown_z - 0.0008))
    vhs_rig.rotation_euler = Euler((0.0, 0.0, math.radians(4.2)), "XYZ")

    pad_x, pad_z = 0.0020, 0.0022
    make_empty("LM_VHS_Spine_TL", Vector((-w * 0.5 + pad_x, -d * 0.5 - 0.0005, h - pad_z)), col, parent=vhs_rig)
    make_empty("LM_VHS_Spine_TR", Vector((w * 0.5 - pad_x, -d * 0.5 - 0.0005, h - pad_z)), col, parent=vhs_rig)
    make_empty("LM_VHS_Spine_BR", Vector((w * 0.5 - pad_x, -d * 0.5 - 0.0005, pad_z)), col, parent=vhs_rig)
    make_empty("LM_VHS_Spine_BL", Vector((-w * 0.5 + pad_x, -d * 0.5 - 0.0005, pad_z)), col, parent=vhs_rig)

    # Curved shadow catcher trimmed cleanly inside TV crown bounds, HIDDEN until shadow pass!
    m_sc = bpy.data.meshes.new("VHS_CrownShadow_Mesh")
    sc = bpy.data.objects.new("VHS_CrownShadow", m_sc)
    sc.parent = crt_rig
    link_to_collection(sc, col)
    bm = bmesh.new()
    nx, ny = 24, 16
    verts = []
    for iy in range(ny + 1):
        vy = (iy / ny) * 2.0 - 1.0
        row = []
        for ix in range(nx + 1):
            ux = (ix / nx) * 2.0 - 1.0
            px = ux * 0.145
            py = 0.005 + vy * 0.062
            pz = 0.412 + crown_height_offset(px, py * 0.35, 0.208, 0.05) + 0.0005
            row.append(bm.verts.new((px, py, pz)))
        verts.append(row)
    for iy in range(ny):
        for ix in range(nx):
            bm.faces.new((verts[iy][ix], verts[iy][ix + 1], verts[iy + 1][ix + 1], verts[iy + 1][ix]))
    bm.to_mesh(m_sc)
    bm.free()
    shade_smooth(sc)
    sc.data.materials.append(mats["catcher"])
    sc.is_shadow_catcher = True
    sc.hide_render = True
    sc.hide_viewport = True

    return vhs_rig, sleeve, cassette, sc


# ---------------------------------------------------------------------------
# Lived-In Bedroom Props (Headphones, VHS Stack, Desk Lamp, Mug, Wall Frame)
# ---------------------------------------------------------------------------

def build_room_props(mats):
    col = get_or_create_collection("Room_Props")

    # 1. Vintage Wired Studio Headphones (left-mid walnut desk X=-0.27, Y=-0.16, Z=0.0)
    hp_rig = make_empty("Desk_Headphones", Vector((-0.27, -0.16, 0.0)), col)
    hp_rig.rotation_euler = Euler((0.0, 0.0, math.radians(24.0)), "XYZ")

    for idx, (ex, ey, ez, rx, rz) in enumerate((
        (-0.048, -0.025, 0.036, math.radians(82.0), math.radians(-14.0)),
        (0.050, 0.028, 0.036, math.radians(82.0), math.radians(16.0)),
    )):
        bpy.ops.mesh.primitive_torus_add(major_radius=0.026, minor_radius=0.011, major_segments=28, minor_segments=14)
        pad = bpy.context.active_object
        pad.name = f"HP_Pad_{idx}"
        pad.parent = hp_rig
        pad.location = (ex, ey, ez)
        pad.rotation_euler = (rx, 0.0, rz)
        pad.scale = (1.0, 1.18, 1.0)
        link_to_collection(pad, col)
        shade_smooth(pad)
        pad.data.materials.append(mats["leather"])

        bpy.ops.mesh.primitive_cylinder_add(vertices=24, radius=0.031, depth=0.014)
        cup = bpy.context.active_object
        cup.name = f"HP_Cup_{idx}"
        cup.parent = hp_rig
        sign = -1.0 if idx == 0 else 1.0
        cup.location = (ex + sign * 0.008, ey + sign * 0.002, ez)
        cup.rotation_euler = (rx, math.radians(90.0), rz)
        link_to_collection(cup, col)
        shade_smooth(cup, angle_deg=45.0)
        cup.data.materials.append(mats["steel"])

    hb_curve = bpy.data.curves.new("HP_Headband_Curve", type="CURVE")
    hb_curve.dimensions = "3D"
    hb_curve.bevel_depth = 0.0075
    hb_curve.bevel_resolution = 5
    sp = hb_curve.splines.new("NURBS")
    hb_pts = [
        (-0.056, -0.026, 0.036),
        (-0.072, -0.075, 0.016),
        (-0.015, -0.125, 0.009),
        (0.055, -0.070, 0.016),
        (0.058, 0.030, 0.036),
    ]
    sp.points.add(len(hb_pts) - 1)
    for idx, p in enumerate(hb_pts):
        sp.points[idx].co = (p[0], p[1], p[2], 1.0)
    sp.use_endpoint_u = True
    hb = bpy.data.objects.new("HP_Headband", hb_curve)
    hb.parent = hp_rig
    link_to_collection(hb, col)
    hb.data.materials.append(mats["leather"])

    cord = bpy.data.curves.new("HP_Cord_Curve", type="CURVE")
    cord.dimensions = "3D"
    cord.bevel_depth = 0.0020
    cord.bevel_resolution = 3
    sp = cord.splines.new("NURBS")
    cord_pts = [
        (-0.056, -0.022, 0.010),
        (-0.10, 0.05, 0.003),
        (-0.06, 0.18, 0.0025),
        (-0.12, 0.36, 0.0025),
        (-0.18, 0.55, 0.0025),
        (-0.22, 0.66, -0.05),
    ]
    sp.points.add(len(cord_pts) - 1)
    for idx, p in enumerate(cord_pts):
        sp.points[idx].co = (p[0], p[1], p[2], 1.0)
    sp.use_endpoint_u = True
    cord_obj = bpy.data.objects.new("HP_Cord", cord)
    cord_obj.parent = hp_rig
    link_to_collection(cord_obj, col)
    cord_obj.data.materials.append(mats["crt_charcoal"])

    # 2. Organic Stack of 3 Vintage VHS Tapes on right-mid desk (X=+0.45, Y=+0.03)
    vhs_stack_rig = make_empty("Desk_VHS_Stack", Vector((0.46, 0.025, 0.0)), col)
    stack_specs = [
        (0.0, 0.0, 0.0, -24.0, mats["vhs_navy"]),
        (-0.004, 0.005, 0.0268, -17.0, mats["vhs_oxblood"]),
        (0.003, -0.003, 0.0536, -29.0, mats["vhs_hero"]),
    ]
    for idx, (vx, vy, vz, yaw_deg, vmat) in enumerate(stack_specs):
        u_rig, _, _ = create_vhs_unit(f"Desk_VHS_{idx}", col, vmat, mats["vhs_cassette"])
        u_rig.parent = vhs_stack_rig
        u_rig.location = Vector((vx, vy, vz))
        u_rig.rotation_euler = Euler((0.0, 0.0, math.radians(yaw_deg)), "XYZ")

    # 3. Switched-Off Articulated Metal Desk Lamp clearly framed in profile to the right of the TV
    lamp_rig = make_empty("Desk_Lamp", Vector((0.665, 0.18, 0.0)), col)
    lamp_rig.rotation_euler = Euler((0.0, 0.0, math.radians(108.0)), "XYZ")

    bpy.ops.mesh.primitive_cylinder_add(vertices=32, radius=0.068, depth=0.016, location=(0, 0, 0.008))
    base = bpy.context.active_object
    base.name = "Lamp_Base"
    base.parent = lamp_rig
    link_to_collection(base, col)
    bev = base.modifiers.new("Bevel", "BEVEL")
    bev.width = 0.0035
    bev.segments = 3
    bpy.context.view_layer.objects.active = base
    bpy.ops.object.modifier_apply(modifier=bev.name)
    shade_smooth(base, angle_deg=42.0)
    base.data.materials.append(mats["iron"])

    arm1 = bpy.data.curves.new("Lamp_Arm_Curve", type="CURVE")
    arm1.dimensions = "3D"
    arm1.bevel_depth = 0.0058
    arm1.bevel_resolution = 4
    sp = arm1.splines.new("POLY")
    arm_pts = [(0.0, 0.0, 0.016), (0.0, 0.035, 0.21), (0.0, -0.09, 0.34), (0.0, -0.125, 0.31)]
    sp.points.add(len(arm_pts) - 1)
    for idx, p in enumerate(arm_pts):
        sp.points[idx].co = (p[0], p[1], p[2], 1.0)
    arm_obj = bpy.data.objects.new("Lamp_Arms", arm1)
    arm_obj.parent = lamp_rig
    link_to_collection(arm_obj, col)
    arm_obj.data.materials.append(mats["steel"])

    bpy.ops.mesh.primitive_cone_add(vertices=32, radius1=0.068, radius2=0.020, depth=0.102, location=(0.0, -0.148, 0.270), rotation=(math.radians(36.0), 0.0, 0.0))
    shade = bpy.context.active_object
    shade.name = "Lamp_Shade"
    shade.parent = lamp_rig
    link_to_collection(shade, col)
    shade_smooth(shade, angle_deg=45.0)
    shade.data.materials.append(mats["iron"])

    # 4. Matte Ceramic Mug on Cork Coaster (right-mid desk X=+0.39, Y=-0.16)
    mug_rig = make_empty("Desk_Mug", Vector((0.395, -0.165, 0.0)), col)
    bpy.ops.mesh.primitive_cylinder_add(vertices=28, radius=0.045, depth=0.005, location=(0.0, 0.0, 0.0025))
    coaster = bpy.context.active_object
    coaster.name = "Mug_Coaster"
    coaster.parent = mug_rig
    link_to_collection(coaster, col)
    shade_smooth(coaster, angle_deg=45.0)
    coaster.data.materials.append(mats["cork"])

    m_mug = bpy.data.meshes.new("Mug_Body_Mesh")
    mug = bpy.data.objects.new("Mug_Body", m_mug)
    mug.parent = mug_rig
    link_to_collection(mug, col)
    bm = bmesh.new()
    prof = [
        (0.0, 0.005),
        (0.034, 0.005),
        (0.037, 0.010),
        (0.038, 0.086),
        (0.036, 0.090),
        (0.033, 0.086),
        (0.032, 0.014),
        (0.0, 0.014),
    ]
    n_rot = 28
    rings = []
    for r, z in prof:
        if r == 0.0:
            v = bm.verts.new((0.0, 0.0, z))
            rings.append([v])
        else:
            rings.append([bm.verts.new((r * math.cos(a), r * math.sin(a), z)) for a in [(i / n_rot) * 2 * math.pi for i in range(n_rot)]])
    for i in range(n_rot):
        j = (i + 1) % n_rot
        bm.faces.new((rings[0][0], rings[1][j], rings[1][i]))
    for k in range(1, len(rings) - 2):
        for i in range(n_rot):
            j = (i + 1) % n_rot
            bm.faces.new((rings[k][i], rings[k][j], rings[k + 1][j], rings[k + 1][i]))
    for i in range(n_rot):
        j = (i + 1) % n_rot
        bm.faces.new((rings[-1][0], rings[-2][i], rings[-2][j]))
    bm.to_mesh(m_mug)
    bm.free()
    shade_smooth(mug)
    mug.data.materials.append(mats["ceramic"])

    hc = bpy.data.curves.new("Mug_Handle_Curve", type="CURVE")
    hc.dimensions = "3D"
    hc.bevel_depth = 0.0044
    hc.bevel_resolution = 4
    sp = hc.splines.new("NURBS")
    for idx, p in enumerate(((0.036, 0.0, 0.070), (0.056, 0.0, 0.066), (0.057, 0.0, 0.031), (0.036, 0.0, 0.024))):
        if idx > 0:
            sp.points.add(1)
        sp.points[idx].co = (p[0], p[1], p[2], 1.0)
    sp.use_endpoint_u = True
    mh = bpy.data.objects.new("Mug_Handle", hc)
    mh.parent = mug_rig
    mh.rotation_euler = Euler((0.0, 0.0, math.radians(-35.0)), "XYZ")
    link_to_collection(mh, col)
    mh.data.materials.append(mats["ceramic"])

    # 5. Shadowed Wall Frame on Back-Right Wall (with matboard + quiet monochrome print)
    def add_box(name, cx, cy, cz, sx, sy, sz, mat):
        m = bpy.data.meshes.new(name + "_Mesh")
        o = bpy.data.objects.new(name, m)
        link_to_collection(o, col)
        bm = bmesh.new()
        bmesh.ops.create_cube(bm, size=1.0)
        for v in bm.verts:
            v.co.x = cx + v.co.x * sx
            v.co.y = cy + v.co.y * sy
            v.co.z = cz + v.co.z * sz
        bm.to_mesh(m)
        bm.free()
        o.data.materials.append(mat)
        return o

    add_box("Wall_Frame_Outer", 0.56, 0.472, 0.52, 0.25, 0.016, 0.31, mats["trim"])
    add_box("Wall_Frame_Mat", 0.56, 0.464, 0.52, 0.22, 0.004, 0.28, mats["matboard"])
    add_box("Wall_Frame_Art", 0.56, 0.461, 0.52, 0.145, 0.003, 0.20, mats["framed_art"])


# ---------------------------------------------------------------------------
# Camera & Atmospheric Cycles Lighting
# ---------------------------------------------------------------------------

def setup_camera_and_lighting(scene, scr_obj, curtain_seam_x):
    col_cam = get_or_create_collection("Camera")
    col_light = get_or_create_collection("Lighting")

    # Camera framed cleanly: both closed curtains + glowing center seam + rod/rings on left,
    # TV centered right of Valen's floating left sidebar, props balanced on right & mid-left!
    cam_data = bpy.data.cameras.new("Room_Camera")
    cam_data.lens = 38.0
    cam_data.sensor_width = 36.0
    cam_data.dof.use_dof = True
    cam_data.dof.focus_object = scr_obj
    cam_data.dof.aperture_fstop = 4.8
    cam_obj = bpy.data.objects.new("Room_Camera", cam_data)
    link_to_collection(cam_obj, col_cam)
    cam_obj.location = Vector((-0.48, -1.44, 0.355))
    target = Vector((-0.075, 0.02, 0.230))
    cam_obj.rotation_euler = (target - cam_obj.location).to_track_quat("-Z", "Y").to_euler()
    scene.camera = cam_obj

    world = bpy.data.worlds.new("Night_Bedroom_World")
    scene.world = world
    if not world.use_nodes:
        world.use_nodes = True
    bg = next((n for n in world.node_tree.nodes if n.type == "BACKGROUND"), None)
    if bg is not None:
        bg.inputs["Color"].default_value = (0.014, 0.018, 0.028, 1.0)
        bg.inputs["Strength"].default_value = 0.32

    def add_area(name, loc, aim, energy, color, size):
        ld = bpy.data.lights.new(name, type="AREA")
        ld.energy = energy
        ld.color = color
        ld.size = size
        lo = bpy.data.objects.new(name, ld)
        lo.location = Vector(loc)
        lo.rotation_euler = (Vector(aim) - lo.location).to_track_quat("-Z", "Y").to_euler()
        link_to_collection(lo, col_light)
        return lo

    # 1. Cool moonlight behind window & curtain seam (grazes both curtain halves + rod + left desk)
    add_area(
        "Light_Moon_Window",
        (curtain_seam_x, 0.92, 0.68),
        (curtain_seam_x + 0.05, -0.05, 0.16),
        energy=22.0,
        color=(0.56, 0.72, 1.0),
        size=0.45,
    )

    # 2. Gentle cool nocturnal bounce across curtain fronts & bedroom wall so pleats & rod read crisply
    add_area(
        "Light_Moon_InteriorBounce",
        (-0.55, -0.45, 0.75),
        (-0.45, 0.35, 0.35),
        energy=3.8,
        color=(0.64, 0.74, 0.96),
        size=1.35,
    )

    # 3. Soft front-left key bounce on brushed silver CRT fascia, VHS top & lower VCR bezel
    add_area(
        "Light_Room_Fill",
        (-0.65, -1.15, 0.85),
        (0.12, 0.04, 0.20),
        energy=6.2,
        color=(0.82, 0.85, 0.94),
        size=1.65,
    )

    # 4. Subtle cool-neutral rim from top-back-right for lamp, VHS stack, mug, and TV right contour
    add_area(
        "Light_Room_Rim",
        (0.95, -0.50, 0.95),
        (0.28, 0.08, 0.20),
        energy=3.6,
        color=(0.84, 0.86, 0.98),
        size=1.4,
    )

    return cam_obj


def configure_render_settings(scene):
    try:
        scene.render.engine = "CYCLES"
    except TypeError:
        pass
    scene.cycles.device = "CPU"
    scene.cycles.samples = 64
    scene.cycles.use_adaptive_sampling = True
    scene.cycles.adaptive_threshold = 0.025
    scene.cycles.use_denoising = True
    scene.cycles.max_bounces = 6
    scene.cycles.diffuse_bounces = 3
    scene.cycles.glossy_bounces = 3
    scene.cycles.transmission_bounces = 4

    scene.render.resolution_x = 1600
    scene.render.resolution_y = 900
    scene.render.resolution_percentage = 100
    scene.render.film_transparent = False
    scene.view_settings.exposure = 0.25


def build_all():
    scene = bpy.context.scene
    clear_scene_data()
    mats = build_materials()
    seam_x = build_architecture_and_desk(mats)
    crt_rig, shell, scr = build_hero_crt(mats)
    build_hero_vhs(mats, crt_rig)
    build_room_props(mats)
    setup_camera_and_lighting(scene, scr, seam_x)
    configure_render_settings(scene)
    bpy.context.view_layer.update()
    print("Built Valen Room 3D scene cleanly. Objects:", len(bpy.data.objects))


if __name__ == "__main__":
    build_all()
