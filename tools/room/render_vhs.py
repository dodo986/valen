# SPDX-License-Identifier: GPL-3.0-only
"""Render a physically grounded vintage VHS cardboard slipcase and curved TV-crown
contact shadow matching Valen's Room CRT scene (~18 deg left yaw, gentle right slope).

Usage:
    blender --background --python tools/room/render_vhs.py

Outputs (written to SCRATCH dir):
    vhs_case.png     RGBA slipcase + tucked cassette only
    vhs_shadow.png   RGBA soft AO contact shadow on the curved TV top crown
    vhs_meta.json    Exact camera-projected front spine quad (normalized 0..1)
"""
import json
import math
import os
import sys

import bpy
import bmesh
from mathutils import Vector, Euler
from bpy_extras.object_utils import world_to_camera_view

OUT_DIR = "/home/dodo986/.gemini/antigravity/brain/9051e176-fc91-4cdf-8f2a-8060c19dc7f7/scratch/crt_scene"
os.makedirs(OUT_DIR, exist_ok=True)

RES_X = 840
RES_Y = 260

# Slipcase dimensions (roughly scaled standard VHS slipcase: 188 x 104 x 25.5 mm)
W = 1.88
D = 1.04
H = 0.255
T = 0.016  # cardboard thickness


def clear_scene():
    bpy.ops.wm.read_factory_settings(use_empty=True)


def make_paperboard_material():
    mat = bpy.data.materials.new("VHS_Paperboard")
    mat.use_nodes = True
    nt = mat.node_tree
    nt.nodes.clear()

    out = nt.nodes.new("ShaderNodeOutputMaterial")
    bsdf = nt.nodes.new("ShaderNodeBsdfPrincipled")
    bsdf.inputs["Roughness"].default_value = 0.88
    if "Specular IOR Level" in bsdf.inputs:
        bsdf.inputs["Specular IOR Level"].default_value = 0.14

    tex_coord = nt.nodes.new("ShaderNodeTexCoord")

    # Fine cardboard fiber noise
    noise_fine = nt.nodes.new("ShaderNodeTexNoise")
    noise_fine.inputs["Scale"].default_value = 180.0
    noise_fine.inputs["Detail"].default_value = 8.0
    noise_fine.inputs["Roughness"].default_value = 0.65
    nt.links.new(tex_coord.outputs["Object"], noise_fine.inputs["Vector"])

    # Broader mottled paper wear
    noise_broad = nt.nodes.new("ShaderNodeTexNoise")
    noise_broad.inputs["Scale"].default_value = 11.0
    noise_broad.inputs["Detail"].default_value = 4.0
    nt.links.new(tex_coord.outputs["Object"], noise_broad.inputs["Vector"])

    # Subtle AO for darkened inner crease and slight edge wear
    ao = nt.nodes.new("ShaderNodeAmbientOcclusion")
    ao.samples = 8
    ao.inputs["Distance"].default_value = 0.12

    mix_col = nt.nodes.new("ShaderNodeMix")
    mix_col.data_type = "RGBA"
    mix_col.inputs["A"].default_value = (0.068, 0.066, 0.074, 1.0)
    mix_col.inputs["B"].default_value = (0.128, 0.124, 0.138, 1.0)
    nt.links.new(noise_broad.outputs["Fac"], mix_col.inputs["Factor"])

    mult_ao = nt.nodes.new("ShaderNodeMix")
    mult_ao.data_type = "RGBA"
    mult_ao.blend_type = "MULTIPLY"
    mult_ao.inputs["Factor"].default_value = 0.58
    nt.links.new(mix_col.outputs["Result"], mult_ao.inputs["A"])
    nt.links.new(ao.outputs["Color"], mult_ao.inputs["B"])

    nt.links.new(mult_ao.outputs["Result"], bsdf.inputs["Base Color"])

    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.16
    bump.inputs["Distance"].default_value = 0.0025
    nt.links.new(noise_fine.outputs["Fac"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])

    nt.links.new(bsdf.outputs["BSDF"], out.inputs["Surface"])
    return mat


def make_cassette_material():
    mat = bpy.data.materials.new("VHS_Cassette_Plastic")
    mat.use_nodes = True
    bsdf = mat.node_tree.nodes.get("Principled BSDF")
    bsdf.inputs["Base Color"].default_value = (0.009, 0.009, 0.011, 1.0)
    bsdf.inputs["Roughness"].default_value = 0.56
    if "Specular IOR Level" in bsdf.inputs:
        bsdf.inputs["Specular IOR Level"].default_value = 0.30
    return mat


def build_slipcase(parent):
    """Build hollow open-left cardboard slipcase cleanly using Solidify (no overlapping cubes)."""
    mesh = bpy.data.meshes.new("VHS_Slipcase_Mesh")
    obj = bpy.data.objects.new("VHS_Slipcase", mesh)
    bpy.context.collection.objects.link(obj)
    obj.parent = parent

    bm = bmesh.new()
    res = bmesh.ops.create_cube(bm, size=1.0)
    for v in res["verts"]:
        v.co.x *= W
        v.co.y *= D
        v.co.z = (v.co.z + 0.5) * H
    # Delete the left end face (-X) so the slipcase is truly hollow/open on the left
    bm.faces.ensure_lookup_table()
    left_faces = [f for f in bm.faces if f.calc_center_median().x < -W * 0.45]
    bmesh.ops.delete(bm, geom=left_faces, context="FACES")
    bm.to_mesh(mesh)
    bm.free()

    # Give the cardboard real physical wall thickness
    solid = obj.modifiers.new("CardboardThickness", "SOLIDIFY")
    solid.thickness = T
    solid.offset = -1.0  # inward so outer dimensions stay exact W x D x H
    bpy.context.view_layer.objects.active = obj
    bpy.ops.object.modifier_apply(modifier=solid.name)

    # Crisp thin bevel on outer edges to catch soft moonlight
    bev = obj.modifiers.new("FoldBevel", "BEVEL")
    bev.width = 0.0045
    bev.segments = 2
    bev.limit_method = "ANGLE"
    bev.angle_limit = math.radians(40)
    bpy.ops.object.modifier_apply(modifier=bev.name)

    obj.data.materials.append(make_paperboard_material())
    return obj


def build_cassette(parent):
    """Dark plastic VHS cassette tucked slightly inside the open left end."""
    mesh = bpy.data.meshes.new("VHS_Cassette_Mesh")
    obj = bpy.data.objects.new("VHS_Cassette", mesh)
    bpy.context.collection.objects.link(obj)
    obj.parent = parent

    bm = bmesh.new()
    res = bmesh.ops.create_cube(bm, size=1.0)
    hw, hd = W * 0.5, D * 0.5
    x0, x1 = -hw + 0.045, hw - T - 0.015
    y0, y1 = -hd + T + 0.012, hd - T - 0.012
    z0, z1 = T + 0.008, H - T - 0.008
    for v in res["verts"]:
        v.co.x = (x0 + x1) * 0.5 + v.co.x * (x1 - x0)
        v.co.y = (y0 + y1) * 0.5 + v.co.y * (y1 - y0)
        v.co.z = (z0 + z1) * 0.5 + v.co.z * (z1 - z0)
    bmesh.ops.bevel(bm, geom=bm.edges[:], offset=0.004, segments=1, affect="EDGES", clamp_overlap=True)
    bm.to_mesh(mesh)
    bm.free()
    obj.data.materials.append(make_cassette_material())
    return obj


def build_crown_shadow_catcher():
    """Gently convex curved surface representing the top crown of the silver CRT TV."""
    mesh = bpy.data.meshes.new("TV_Crown_Catcher")
    obj = bpy.data.objects.new("TV_Crown_Catcher", mesh)
    bpy.context.collection.objects.link(obj)

    bm = bmesh.new()
    nx, ny = 24, 16
    cw, cd = 3.4, 2.0
    verts = []
    for iy in range(ny + 1):
        row = []
        v = (iy / ny) * 2.0 - 1.0
        for ix in range(nx + 1):
            u = (ix / nx) * 2.0 - 1.0
            x = u * cw * 0.5
            y = v * cd * 0.5
            # Very gentle convex arch matching the Magnavox silver TV crown
            z = -0.022 * (u * u) - 0.012 * (v * v)
            row.append(bm.verts.new((x, y, z)))
        verts.append(row)
    for iy in range(ny):
        for ix in range(nx):
            bm.faces.new((
                verts[iy][ix],
                verts[iy][ix + 1],
                verts[iy + 1][ix + 1],
                verts[iy + 1][ix],
            ))
    bm.to_mesh(mesh)
    bm.free()
    for p in mesh.polygons:
        p.use_smooth = True

    mat = bpy.data.materials.new("Catcher_Mat")
    mat.use_nodes = True
    bsdf = mat.node_tree.nodes.get("Principled BSDF")
    bsdf.inputs["Base Color"].default_value = (0.28, 0.28, 0.30, 1.0)
    bsdf.inputs["Roughness"].default_value = 0.72
    obj.data.materials.append(mat)
    obj.is_shadow_catcher = True
    return obj


def setup_lighting_and_world(scene):
    world = bpy.data.worlds.new("NightRoom")
    scene.world = world
    world.use_nodes = True
    bg = world.node_tree.nodes.get("Background")
    bg.inputs["Color"].default_value = (0.018, 0.022, 0.030, 1.0)
    bg.inputs["Strength"].default_value = 0.55

    # Soft cool-neutral moonlight from left curtains (strong grazing angle reveals left bevel & notch)
    key = bpy.data.lights.new("MoonKey", type="AREA")
    key.energy = 115.0
    key.color = (0.80, 0.87, 1.0)
    key.size = 2.2
    key_obj = bpy.data.objects.new("MoonKey", key)
    bpy.context.collection.objects.link(key_obj)
    key_obj.location = (-3.1, -1.6, 1.15)
    direction = Vector((0.0, 0.0, 0.12)) - key_obj.location
    key_obj.rotation_euler = direction.to_track_quat("-Z", "Y").to_euler()

    # Subtle ambient bounce from top-front (helps contact shadow read naturally dark & soft)
    fill = bpy.data.lights.new("TopFill", type="AREA")
    fill.energy = 28.0
    fill.color = (0.88, 0.86, 0.94)
    fill.size = 4.0
    fill_obj = bpy.data.objects.new("TopFill", fill)
    bpy.context.collection.objects.link(fill_obj)
    fill_obj.location = (0.4, -2.2, 1.85)
    fdir = Vector((0.0, 0.0, 0.10)) - fill_obj.location
    fill_obj.rotation_euler = fdir.to_track_quat("-Z", "Y").to_euler()

    # Very subtle rim highlight on the right bevel
    rim = bpy.data.lights.new("Rim", type="AREA")
    rim.energy = 22.0
    rim.color = (0.90, 0.90, 0.96)
    rim.size = 2.0
    rim_obj = bpy.data.objects.new("Rim", rim)
    bpy.context.collection.objects.link(rim_obj)
    rim_obj.location = (2.8, 0.8, 1.2)
    rdir = Vector((0.0, 0.0, 0.12)) - rim_obj.location
    rim_obj.rotation_euler = rdir.to_track_quat("-Z", "Y").to_euler()


def setup_camera(scene):
    cam_data = bpy.data.cameras.new("Cam")
    cam_data.lens = 54.0
    cam_data.sensor_width = 36.0
    cam_obj = bpy.data.objects.new("Cam", cam_data)
    bpy.context.collection.objects.link(cam_obj)
    scene.camera = cam_obj

    # ~18 deg from left, just above/level with screen center matching scene_master.png perspective
    yaw = math.radians(17.0)
    dist = 4.20
    elev = 0.08
    cam_obj.location = (-math.sin(yaw) * dist, -math.cos(yaw) * dist, elev)
    target = Vector((0.0, -0.02, 0.115))
    direction = target - cam_obj.location
    cam_obj.rotation_euler = direction.to_track_quat("-Z", "Y").to_euler()
    return cam_obj


def configure_render(scene):
    scene.render.engine = "CYCLES"
    scene.cycles.device = "CPU"
    scene.cycles.samples = 48
    scene.cycles.use_denoising = True
    scene.render.resolution_x = RES_X
    scene.render.resolution_y = RES_Y
    scene.render.resolution_percentage = 100
    scene.render.film_transparent = True
    scene.render.image_settings.file_format = "PNG"
    scene.render.image_settings.color_mode = "RGBA"
    scene.view_settings.view_transform = "Standard"
    scene.view_settings.look = "None"
    scene.view_settings.exposure = 0.0


def main():
    clear_scene()
    scene = bpy.context.scene
    configure_render(scene)
    setup_lighting_and_world(scene)
    cam = setup_camera(scene)

    rig = bpy.data.objects.new("VHS_Rig", None)
    bpy.context.collection.objects.link(rig)
    # Match tiny natural resting angle on the TV crown
    rig.rotation_euler = Euler((0.0, math.radians(0.0), math.radians(0.0)), "XYZ")

    slip = build_slipcase(rig)
    cass = build_cassette(rig)
    catcher = build_crown_shadow_catcher()

    bpy.context.view_layer.update()

    # Exact 3D front spine corners (inset 0.008 inside bevel for clean print margin)
    hw, hd = W * 0.5, D * 0.5
    pad_x = 0.010
    pad_z = 0.010
    local_corners = [
        Vector((-hw + pad_x, -hd - 0.002, H - pad_z)),  # TL
        Vector((hw - pad_x, -hd - 0.002, H - pad_z)),   # TR
        Vector((hw - pad_x, -hd - 0.002, pad_z)),       # BR
        Vector((-hw + pad_x, -hd - 0.002, pad_z)),      # BL
    ]
    mat_w = rig.matrix_world
    spine_quad = []
    for c in local_corners:
        p = world_to_camera_view(scene, cam, mat_w @ c)
        spine_quad.append([round(float(p.x), 5), round(float(1.0 - p.y), 5)])

    # Bottom edge slope angle in image pixel space
    dx = (spine_quad[2][0] - spine_quad[3][0]) * RES_X
    dy = (spine_quad[2][1] - spine_quad[3][1]) * RES_Y
    slope_deg = math.degrees(math.atan2(dy, dx))

    meta = {
        "imageSize": [RES_X, RES_Y],
        "spineQuad": spine_quad,
        "bottomEdgeSlopeDeg": round(slope_deg, 3),
    }
    meta_path = os.path.join(OUT_DIR, "vhs_meta.json")
    with open(meta_path, "w") as f:
        json.dump(meta, f, indent=2)
    print("Wrote", meta_path, meta)

    # Pass 1: VHS slipcase + tucked cassette (no shadow catcher visible)
    catcher.hide_render = True
    slip.visible_camera = True
    cass.visible_camera = True
    scene.render.filepath = os.path.join(OUT_DIR, "vhs_case.png")
    bpy.ops.render.render(write_still=True)

    # Pass 2: Curved TV-crown AO contact shadow only
    catcher.hide_render = False
    slip.visible_camera = False
    cass.visible_camera = False
    scene.render.filepath = os.path.join(OUT_DIR, "vhs_shadow.png")
    bpy.ops.render.render(write_still=True)

    print("Rendered vhs_case.png and vhs_shadow.png")


if __name__ == "__main__":
    main()
