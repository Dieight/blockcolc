"""Generate the native settlement's poplar resources without reading any game assets."""
import json
import struct
import zlib


def tile(name, rgb):
    rows = bytearray()
    leaves = name.endswith("_leaves")
    for y in range(16):
        rows.append(0)
        for x in range(16):
            noise = (x*97 + y*173 + x*y*31) % 37
            light = noise - 17
            alpha = 255
            if leaves:
                alpha = 0 if noise < 4 else 255
            elif name.endswith("_log"):
                light += ((x*5 + y//6) % 7 - 3)*6
            elif name.endswith("log_top"):
                light += (max(abs(2*x-15),abs(2*y-15)) % 6 - 2)*5
            else:
                light -= 27 if y%4==0 or (x+(y//4)*7)%16==0 else 0
                if name.endswith("door_top") and 3<=x<=12 and 3<=y<=11:
                    alpha = 0 if x not in (7,8) else 255
            rows.extend(max(0,min(255,c+light)) for c in rgb)
            rows.append(alpha)
    def chunk(tag, data):
        return struct.pack(">I",len(data))+tag+data+struct.pack(">I",zlib.crc32(tag+data))
    return (b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",16,16,8,6,0,0,0))
            +chunk(b"IDAT",zlib.compress(rows))+chunk(b"IEND",b""))


def write_resources(jar):
    namespace="blockcolc_view"
    def write(path,value):
        jar.writestr(path,json.dumps(value,separators=(",",":")))
    def shape(name,parent,**textures):
        write(f"assets/{namespace}/models/block/{name}.json",
              {"parent":"minecraft:block/"+parent,"textures":{k:"minecraft:block/"+v for k,v in textures.items()}})
    def model(name,**rotation):
        return {"model":namespace+":block/"+name,**rotation}
    def states(name,variants):
        write(f"assets/{namespace}/blockstates/{name}.json",{"variants":variants})
    # Keep native texture identifiers so users' compatible material packs can replace them.
    colors={"red_poplar_leaves":(182,77,73),"orange_poplar_leaves":(210,123,60),"yellow_poplar_leaves":(212,184,76),
            "poplar_log":(117,115,94),"poplar_log_top":(171,145,92),"poplar_planks":(182,151,106),
            "poplar_door_top":(182,151,106),"poplar_door_bottom":(182,151,106)}
    for name,color in colors.items():
        jar.writestr("assets/minecraft/textures/block/"+name+".png",tile(name,color))
    leaves=[name for name in colors if name.endswith("_leaves")]
    for name in [*leaves,"poplar_planks"]:
        shape(name,"cube_all",all=name)
        states(name,{"":model(name)})
    write("data/minecraft/tags/block/leaves.json",{"replace":False,"values":[namespace+":"+n for n in leaves]})
    shape("poplar_log","cube_column",end="poplar_log_top",side="poplar_log")
    states("poplar_log",{"axis=y":model("poplar_log"),"axis=x":model("poplar_log",x=90,y=90),
                         "axis=z":model("poplar_log",x=90)})
    variants={}
    for half,height in (("lower","bottom"),("upper","top")):
        for hinge in ("left","right"):
            for opened in (False,True):
                suffix=f"{height}_{hinge}"+("_open" if opened else "")
                name="poplar_door_"+suffix
                shape(name,"door_"+suffix,bottom="poplar_door_bottom",top="poplar_door_top")
                for face,base in (("east",0),("south",90),("west",180),("north",270)):
                    angle=(base+(90 if hinge=="left" else -90)*opened)%360
                    key=f"facing={face},half={half},hinge={hinge},open={str(opened).lower()}"
                    variants[key]=model(name,**({"y":angle} if angle else {}))
    states("poplar_door",variants)
