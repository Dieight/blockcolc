"""Authored bridge resources shared by the local build and split contents verifier."""
from pathlib import Path
from poplar_assets import write_resources as write_poplars


def write_resources(jar):
    write_poplars(jar)
    material = Path(__file__).resolve().parent.parent / "native-android/world-filament/src/main/materials/night-field.glsl.in"
    source = material.read_text("utf8")
    # The same procedural function is bound to Filament uniforms in the classic
    # renderer and to a Minecraft DynamicTransforms block in the Fabric bridge.
    functions = source[source.index("float bcSkyHash("):]
    jar.writestr("assets/blockcolc_view/shaders/include/night_field.glsl", functions)
