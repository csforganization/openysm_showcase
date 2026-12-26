"""Small authored hand rig for the isolated first-person rendering probe."""

import json

from scenario import make_model


def make_rig(instance):
    make_model(instance, size=16, opaque_texture=True)
    model = instance / "config/openysm_showcase_client/models/custom/showcase-fixture"

    def put(name, data):
        (model / name).write_text(json.dumps(data), encoding="utf-8")

    def bone(name, parent=None, mesh=False, pivot=(-4, 9, 0)):
        result = {"name": name, "pivot": pivot}
        if parent:
            result["parent"] = parent
        if mesh:
            result["cubes"] = [{"origin": pivot, "size": [2, 2, 2], "uv": [0, 0]}]
        return result

    def geometry(bones):
        return {"format_version": "1.12.0", "minecraft:geometry": [{
            "description": {"identifier": "geometry.hand_probe", "texture_width": 16, "texture_height": 16},
            "bones": bones}]}

    # The two locators intentionally share a parent so both actions can select one prop.
    props = ("Sword", "Alternate", "Charged", "Rod", "ShortId", "Tagged", "Axe", "Shield", "Guard",
             "Trident", "Lance", "Bow")
    put("main.json", geometry([
        bone("Head", mesh=True, pivot=(0, 24, 0)), bone("Upper", pivot=(0, 17, 0)),
        bone("RightArm", "Upper", pivot=(-4, 16, 0)), bone("LeftArm", "Upper", pivot=(4, 16, 0)),
        bone("RightHandLocator", "RightArm"), bone("LeftHandLocator", "RightArm", pivot=(4, 9, 0)),
        *(bone("Probe" + name, "RightArm", True) for name in props),
        bone("ProbeEdge", "ProbeSword", True), bone("ProbeAura", "Upper", True, (0, 18, -10)),
        bone("ProbeCenter", "Upper", True, (0, 12, -5)),
        bone("ProbeShock", None, True, (-4, 18, -11))]))
    put("arm.json", geometry([bone("RightArm", mesh=True), bone("LeftArm", mesh=True, pivot=(4, 9, 0))]))
    put("ysm.json", {"spec": 2, "files": {"player": {
        "model": {"main": "main.json", "arm": "arm.json"}, "texture": "surface.png",
        "animation": {"arm": "slots.json", "main": "base.json", "fp_arm": "fp.arm.json"},
        "animation_controllers": ["controller.json"]}}})

    def clips(name, entries):
        put(name, {"format_version": "1.8.0", "animations": entries})

    def clip(scales, loop=True):
        return {"loop": loop, "animation_length": 1 if loop else 0.4,
                "bones": {name: {"scale": value} for name, value in scales.items()}}

    clips("base.json", {"base": clip({"Probe" + name: 0 for name in (*props, "Edge", "Aura", "Shock", "Center")})})
    put("controller.json", {"format_version": "1.10.0", "animation_controllers": {"player.pre_main": {
        "initial_state": "start", "states": {"start": {"animations": ["base"]}}}}})
    clips("fp.arm.json", {"parallel0": {"loop": True, "animation_length": 1,
                                       "bones": {"RightArm": {"rotation": [0, 0, 0]}}}})
    right, left = "RightHandLocator", "LeftHandLocator"
    clips("slots.json", {
        "hold_mainhand$minecraft:diamond_sword": clip({right: 0, "ProbeSword": 1, "ProbeAlternate": 0}),
        "hold_mainhand$iron_sword": clip({right: 0, "ProbeShortId": 1}),
        "hold_mainhand#minecraft:swords": clip({right: 0, "ProbeTagged": 1}),
        "hold_mainhand:axe": clip({right: 0, "ProbeAxe": 1}),
        "hold_mainhand:spear": clip({right: 0, "ProbeTrident": 1}),
        "hold_mainhand:lance": clip({right: 0, "ProbeLance": 1}),
        "hold_mainhand:charged_crossbow": clip({right: 0, "ProbeCharged": 1}),
        "hold_offhand:charged_crossbow": clip({left: 0, "ProbeCharged": 1}),
        "hold_mainhand:fishing": clip({right: 0, "ProbeRod": 1}),
        "hold_mainhand:bow": clip({right: 0, "ProbeBow": 1}),
        # A centered draw really replaces the same bow. Do not confuse this with the shield's aura.
        "use_mainhand:bow": clip({right: 0, left: 0, "ProbeBow": 0, "ProbeCenter": 1, "ProbeShock": 1}),
        "hold_mainhand:shield": clip({right: 0, "ProbeShield": 1}),
        "hold_offhand$minecraft:shield": clip({left: 0, "ProbeSword": 1}),
        # The sword (a different stack) is collapsed. The center aura is not the shield.
        "use_mainhand$minecraft:shield": clip({right: 0, left: 0, "ProbeSword": 0, "ProbeGuard": 1, "ProbeAura": 1}),
        "use_offhand$minecraft:shield": clip({left: 0, "ProbeSword": 1, "ProbeEdge": 1, "ProbeShock": 1}),
        "swing$minecraft:diamond_sword": clip({right: 0, "ProbeSword": 0, "ProbeAlternate": 1,
                                               "ProbeShock": 1}, loop=False)})
