export type LocalBuiltinCategory = "building" | "daily-reward";

export interface LocalBuiltinSource {
  readonly category: LocalBuiltinCategory;
  readonly id: string;
  readonly description: string;
}

/** Stable catalogue metadata shared by conversion and the packaged catalogue.
 * Raw Litematic inputs stay in the workspace; this module loads no voxel assets. */
export const LOCAL_BUILTIN_SOURCES: Readonly<Record<string, LocalBuiltinSource>> = Object.freeze({
  "Dieight的高级火柴盒.litematic": {
    category: "building", id: "builtin-local-advanced-matchbox",
    description: "Dieight的高级火柴盒：方正的火柴盒小屋，以简洁立面呈现紧凑轮廓。",
  },
  "Dieight的高级火柴盒plus.litematic": {
    category: "building", id: "builtin-local-advanced-matchbox-plus",
    description: "Dieight的高级火柴盒plus：在方盒外形上增加层次的进阶小屋。",
  },
  "Dieight的高级火柴盒pro.litematic": {
    category: "building", id: "builtin-local-advanced-matchbox-pro",
    description: "Dieight的高级火柴盒pro：轮廓更丰富、立面更完整的火柴盒住宅。",
  },
  "GYPpro的简易小仓库.litematic": {
    category: "building", id: "builtin-local-gyp-simple-warehouse",
    description: "GYPpro的简易小仓库：以方正体量和简洁屋顶构成的小型仓库。",
  },
  "Dieight的神秘附魔台.litematic": {
    category: "daily-reward", id: "builtin-local-mysterious-enchanting-table",
    description: "Dieight的神秘附魔台：以附魔台为中心的神秘魔法角落。",
  },
  "Dieight的小别墅.litematic": {
    category: "building", id: "builtin-local-small-villa",
    description: "Dieight的小别墅：有舒展屋顶与开阔立面的独栋小别墅。",
  },
  "Dieight的小水箱.litematic": {
    category: "daily-reward", id: "builtin-local-small-water-tank",
    description: "Dieight的小水箱：小巧的储水装饰，以方正箱体呈现水面。",
  },
  "karry_steven的豪宅.litematic": {
    category: "building", id: "builtin-local-gkr-mansion",
    description: "karry_steven的豪宅：体量宽阔、层次分明的宅邸。",
  },
  "GYPpro的豪宅（一层）.litematic": {
    category: "building", id: "builtin-local-gyp-mansion-first-floor",
    description: "GYPpro的豪宅（一层）：以宽大的首层平面展开的宅邸雏形。",
  },
  "m0m0kA_QWQ的小黄鸭.litematic": {
    category: "daily-reward", id: "builtin-local-wqh-yellow-duck",
    description: "m0m0kA_QWQ的小黄鸭：小黄鸭造型装饰，有圆润身体和醒目的喙。",
  },
  "Dieight的挂机池.litematic": {
    category: "daily-reward", id: "builtin-local-dieight-afk-pool",
    description: "Dieight的挂机池：围绕水面搭成的小型挂机池，池沿勾勒出紧凑轮廓。",
  },
  "Dieight的圣诞树.litematic": {
    category: "building", id: "builtin-local-dieight-christmas-tree",
    description: "Dieight的圣诞树：层层收拢的枝叶与节日装点组成一棵方块圣诞树。",
  },
  "Dieight的昔涟Q版手办_byMC烤河马.litematic": {
    category: "building", id: "builtin-local-dieight-xilian-figurine",
    description: "Dieight的昔涟Q版手办（MC烤河马制作）：以方块塑成的Q版人物手办，呈现鲜明的人物轮廓。",
  },
  "GYPpro的挂机点.litematic": {
    category: "daily-reward", id: "builtin-local-gyp-afk-spot",
    description: "GYPpro的挂机点：集中布置的紧凑挂机角落，以小巧方块构件组成。",
  },
  "GYPpro的昔涟-仪式剑.litematic": {
    category: "building", id: "builtin-local-gyp-ritual-sword",
    description: "GYPpro的昔涟-仪式剑：以细长剑身和醒目剑饰构成的仪式剑造型。",
  },
  "GYPpro的樱花仓库熔炉.litematic": {
    category: "building", id: "builtin-local-gyp-cherry-storage-furnace",
    description: "GYPpro的樱花仓库熔炉：以樱花木搭起的仓储与熔炉建筑，兼具温柔配色和实用布局。",
  },
  "GYPpro的樱花树.litematic": {
    category: "building", id: "builtin-local-gyp-cherry-tree",
    description: "GYPpro的樱花树：舒展的枝干托起层叠花冠，形成柔和的樱花树轮廓。",
  },
  "m0m0kA_QWQ的神秘小房子.litematic": {
    category: "building", id: "builtin-local-momo-mysterious-house",
    description: "m0m0kA_QWQ的神秘小房子：紧凑屋身与独特屋顶组成一间神秘小屋。",
  },
  "Togawa15akiko的豪宅.litematic": {
    category: "building", id: "builtin-local-togawa-mansion",
    description: "Togawa15akiko的豪宅：宽阔宅邸以丰富的体量和立面层次展开。",
  },
  "Togawa15akiko的刷铁机.litematic": {
    category: "building", id: "builtin-local-togawa-iron-farm",
    description: "Togawa15akiko的刷铁机：分层平台与收集结构组成的方块机械建筑。",
  },
  "zdrcgubjo4的铁傀儡.litematic": {
    category: "daily-reward", id: "builtin-local-zdrcgubjo4-iron-golem",
    description: "zdrcgubjo4的铁傀儡：宽肩长臂的铁傀儡造型，以方块呈现守卫姿态。",
  },
  "zdrcgubjo4的小喷泉.litematic": {
    category: "building", id: "builtin-local-zdrcgubjo4-small-fountain",
    description: "zdrcgubjo4的小喷泉：围绕中央水景展开的小型喷泉，池边构件形成整齐轮廓。",
  },
  "潮汐港·港湾钟楼.litematic": {
    category: "building", id: "builtin-local-tidal-harbor-clocktower",
    description: "可穿行的石拱上立着双面钟，铜瓦尖顶是港口的路标。",
  },
  "潮汐港·海雾温室.litematic": {
    category: "building", id: "builtin-local-tidal-harbor-conservatory",
    description: "层层玻璃架在铜肋下，细窄步道从几畦海边苗圃中穿过。",
  },
  "潮汐港·修船坞.litematic": {
    category: "building", id: "builtin-local-tidal-harbor-drydock",
    description: "木制门吊跨过船台，托架上停着一艘尚未封舱的木船。",
  },
  "潮汐港·海运会馆.litematic": {
    category: "building", id: "builtin-local-tidal-harbor-exchange",
    description: "两翼廊房抱住罗盘庭院，高窗大厅留给海商议事与查阅账册。",
  },
  "潮汐港·渡船驿站.litematic": {
    category: "building", id: "builtin-local-tidal-harbor-ferry",
    description: "候船棚靠着石岸，一艘白色短渡船用跳板连到木栈道。",
  },
  "潮汐港·白岬灯塔.litematic": {
    category: "building", id: "builtin-local-tidal-harbor-lighthouse",
    description: "赭色腰线环绕石灰岩灯塔，铜顶下的玻璃灯室俯瞰码头。",
  },
  "潮汐港·渔获市集.litematic": {
    category: "building", id: "builtin-local-tidal-harbor-market",
    description: "三座条纹棚围绕取水泵，小冷藏间接住从摊位送来的货箱。",
  },
  "潮汐港·观潮书亭.litematic": {
    category: "building", id: "builtin-local-tidal-harbor-pavilion",
    description: "八角铜檐下是敞开的书架与阅览桌，阶台四面都能看潮。",
  },
  "潮汐港·引航所.litematic": {
    category: "building", id: "builtin-local-tidal-harbor-pilot-station",
    description: "窗边是海图桌，偏置的瞭望塔顶挂着醒目的引航信号旗。",
  },
  "潮汐港·渔灯茶馆.litematic": {
    category: "building", id: "builtin-local-tidal-harbor-teahouse",
    description: "暖铜凸窗和二楼木阳台错开，灯光落在临海的长凳上。",
  },
  "潮汐港·潮汐磨坊.litematic": {
    category: "building", id: "builtin-local-tidal-harbor-tide-mill",
    description: "水道绕过石基磨房，两道木轮辐和闸桥一起跨在水面上。",
  },
  "潮汐港·吊机货栈.litematic": {
    category: "building", id: "builtin-local-tidal-harbor-warehouse",
    description: "三开间货门通向木码头，吊臂悬着一桶待装的货物。",
  },
  "霜岭山站·松脊索道站.litematic": {
    category: "building", id: "builtin-local-snowline-ropeway",
    description: "红色吊厢停在松脊站的架空索道上，检票台和山线图设在木梁下。",
  },
  "霜岭山站·雪线气象台.litematic": {
    category: "building", id: "builtin-local-snowline-observatory",
    description: "雪线上的石台托起铜制观测筒，塔内藏着记录云况和风向的桌案。",
  },
  "霜岭山站·炉火旅舍.litematic": {
    category: "building", id: "builtin-local-snowline-lodge",
    description: "沿宽檐进屋能看见石砌炉火，楼上朝雪坡的窗旁摆着几张暖色卧铺。",
  },
  "霜岭山站·冰湖廊桥.litematic": {
    category: "building", id: "builtin-local-snowline-ice-bridge",
    description: "木廊桥跨在冰蓝水道上，走到中段便有开窗的座席可以歇脚。",
  },
  "霜岭山站·雪橇工坊.litematic": {
    category: "building", id: "builtin-local-snowline-sled-workshop",
    description: "橙色雪橇停在工坊外的木轨上，侧间留下了修整滑板的工作台。",
  },
  "霜岭山站·暖手雪灯.litematic": {
    category: "daily-reward", id: "builtin-local-snowline-handwarmer",
    description: "深石包住暖橙灯芯，灯座落在一小片雪地上。",
  },
  "霜岭山站·雪地木橇.litematic": {
    category: "daily-reward", id: "builtin-local-snowline-pocket-sled",
    description: "小木橇的两根滑板向上翘起，上面铺一块橙色坐垫。",
  },
  "霜岭山站·雪线指路牌.litematic": {
    category: "daily-reward", id: "builtin-local-snowline-trailpost",
    description: "两块错开的彩色路标挂在雪线木柱上。",
  },
  "赤岩绿洲·层岩商旅院.litematic": {
    category: "building", id: "builtin-local-redrock-oasis-caravan-court",
    description: "砂岩房间和布棚围着取水的小院，靠墙的梯子把行旅带到屋顶。",
  },
  "赤岩绿洲·风塔茶院.litematic": {
    category: "building", id: "builtin-local-redrock-oasis-windcatcher",
    description: "高处四向的风口耸在绿釉屋顶之上，阴凉的院里摆着茶桌。",
  },
  "赤岩绿洲·砂窑陶坊.litematic": {
    category: "building", id: "builtin-local-redrock-oasis-pottery",
    description: "赤砂岩的圆窑和烟道连着陶坊，坯架与上釉长台面对同一处晒场。",
  },
  "赤岩绿洲·星井观测台.litematic": {
    category: "building", id: "builtin-local-redrock-oasis-starwell",
    description: "星形铺砖围住中央的露天井孔，浅色石梯通往环形观星台。",
  },
  "赤岩绿洲·棕榈渠园.litematic": {
    category: "building", id: "builtin-local-redrock-oasis-palm-garden",
    description: "两道浅渠分开棕榈与花畦，绿釉亭的座席朝向池水。",
  },
  "赤岩绿洲·绿釉水钵.litematic": {
    category: "daily-reward", id: "builtin-local-redrock-oasis-glazed-bowl",
    description: "绿釉围着一格清水，角上搁一只小陶盆。",
  },
  "赤岩绿洲·陶罐托架.litematic": {
    category: "daily-reward", id: "builtin-local-redrock-oasis-pot-stand",
    description: "深木矮架晾晒几只深浅不同的陶罐。",
  },
  "赤岩绿洲·绿洲矮凳.litematic": {
    category: "daily-reward", id: "builtin-local-redrock-oasis-shaded-stool",
    description: "窄小的凉棚刚好给一张铺绿垫的砂岩矮凳遮阴。",
  },
  "林间工艺村·树冠书屋.litematic": {
    category: "building", id: "builtin-local-woodland-craft-canopy-library",
    description: "带绿檐的小书屋架在橡树枝干上，木梯连着树下和树冠两处书架。",
  },
  "林间工艺村·蜂语小屋.litematic": {
    category: "building", id: "builtin-local-woodland-craft-apiary",
    description: "蜂蜜色窗子和屋外的一排蜂箱相对，室内有试蜜桌和储桶。",
  },
  "林间工艺村·染布作坊.litematic": {
    category: "building", id: "builtin-local-woodland-craft-dye-works",
    description: "三色布样在院里晾晒，半敞棚里摆着染槽、织机和配色台。",
  },
  "林间工艺村·榫卯木作坊.litematic": {
    category: "building", id: "builtin-local-woodland-craft-joinery",
    description: "原木在侧廊分好长短，木作台上方悬着手锯与三角尺。",
  },
  "林间工艺村·萤灯乐亭.litematic": {
    category: "building", id: "builtin-local-woodland-craft-lantern-stage",
    description: "弧形座席围着一座绿檐小台，台上立着高低错落的木制音管。",
  },
  "林间工艺村·蜂蜜小架.litematic": {
    category: "daily-reward", id: "builtin-local-woodland-craft-honey-rack",
    description: "暖黄色蜜罐夹在两根木柱之间，旁边摆着一盆蕨。",
  },
  "林间工艺村·叶影书台.litematic": {
    category: "daily-reward", id: "builtin-local-woodland-craft-trail-lectern",
    description: "苔边石座托着一张小书台，旁边的灯照着翻阅处。",
  },
  "林间工艺村·喂鸟台.litematic": {
    category: "daily-reward", id: "builtin-local-woodland-craft-bird-feeder",
    description: "绿瓦小檐下伸出两只落脚板，给林间小鸟留一个食槽。",
  },
  "村口驿站.litematic": {
    category: "building", id: "builtin-local-founding-post-house",
    description: "白桦墙配深木坡顶，檐灯照着门廊和室内的信架。",
  },
  "桥头杂货铺.litematic": {
    category: "building", id: "builtin-local-founding-general-store",
    description: "橙白布棚下是敞开的货台，屋里摆着成排储桶。",
  },
  "石墩粮仓.litematic": {
    category: "building", id: "builtin-local-founding-granary",
    description: "石墩托起木仓，沿爬梯上平台，里面收着谷袋和谷桶。",
  },
  "微缩瓶景·浮鸭倒影.litematic": {
    category: "building", id: "builtin-local-bottle-duck-reflection",
    description: "软木塞玻璃瓶中浮着一只青头小鸭，平静水面下映出对称倒影、枯枝新芽与随波海带。",
  },
  "微缩瓶景·漂流灯塔.litematic": {
    category: "building", id: "builtin-local-bottle-lighthouse-cove",
    description: "细长漂流瓶托起红白条纹灯塔与深石海崖，铜顶暖灯照向木栈道、小帆船与水下珊瑚。",
  },
  "微缩瓶景·樱落庭灯.litematic": {
    category: "building", id: "builtin-local-bottle-sakura-pond",
    description: "深木盖圆腹玻璃罐里探出一株斜倚樱花盆景，小拱桥与石庭灯守着游动锦鲤的青池。",
  },
  "微缩瓶景·雪夜松屋.litematic": {
    category: "building", id: "builtin-local-bottle-snowglobe-cabin",
    description: "铜牌木座雪景球罩住积雪尖顶木屋与暖橙窗火，炊烟、霜松与冰湖灯柱在细雪中静立。",
  },
  "微缩瓶景·星穹晶洞.litematic": {
    category: "building", id: "builtin-local-bottle-amethyst-moon",
    description: "铜塞药水瓶底裂开紫水晶晶洞，弯月与细链灵魂灯悬在深暗星幕之间微光流转。",
  },
  "微缩瓶景·沙海月泉.litematic": {
    category: "building", id: "builtin-local-bottle-desert-oasis",
    description: "陶塞玻璃瓶收进红金沙丘与一弯翡翠绿洲，斜生椰枣树与土坯拱门映着落日微光。",
  },
  "哈基米的猫爪小馆·猫耳咖啡屋.litematic": {
    category: "building", id: "builtin-local-hakimi-catcafe-espresso",
    description: "屋顶翘起一对猫耳天窗，条纹棚下摆着临街咖啡窗、花箱与暖灯吧台。",
  },
  "哈基米的猫爪小馆·晒太阳猫爬架塔.litematic": {
    category: "building", id: "builtin-local-hakimi-catcafe-tower",
    description: "四层错落木台盘绕磨爪木柱向上延展，吊着毛线球暖灯通往玻璃晒太阳阁。",
  },
  "哈基米的猫爪小馆·锦鲤鱼糕亭.litematic": {
    category: "building", id: "builtin-local-hakimi-catcafe-koipavilion",
    description: "木拱桥跨过游着橙白锦鲤的石池，红柱翘檐亭里飘着烤炉暖光与茶香。",
  },
  "暮云星廊·紫晶星仪台.litematic": {
    category: "building", id: "builtin-local-hakimi-astral-orrery",
    description: "八角深板岩柱廊托起交错铜金浑天仪环，中央悬浮着散发柔光的紫晶星核。",
  },
  "暮云星廊·浮灯钟鸣阁.litematic": {
    category: "building", id: "builtin-local-hakimi-astral-belltower",
    description: "细长飞扶壁高塔嵌满蓝紫尖拱彩窗，氧化铜尖顶下的敞廊悬着金色大钟与魂灯。",
  },
  "暮云星廊·月华水晶温室.litematic": {
    category: "building", id: "builtin-local-hakimi-astral-conservatory",
    description: "淡蓝与品红彩玻穹顶罩住下沉月泉水镜，杜鹃花丛、紫晶簇与观星书案错落其间。",
  },
  "青瓦竹院·听雨重檐阁.litematic": {
    category: "building", id: "builtin-local-hakimi-bamboo-pavilion",
    description: "白墙黛瓦间开出一轮月洞门，双层青瓦飞檐与二楼竹栏回廊在翠竹旁静听雨声。",
  },
  "青瓦竹院·叠翠曲水茶轩.litematic": {
    category: "building", id: "builtin-local-hakimi-bamboo-teahouse",
    description: "竹木拱桥连起白沙汀步与临水茶轩，溪流穿堂而过，岸边一株红叶盆景映着暖烛。",
  },
  "青瓦竹院·百草药匣楼.litematic": {
    category: "building", id: "builtin-local-hakimi-bamboo-apothecary",
    description: "二层青瓦木楼门前架着竹制晒药棚，屋内满墙药匣、炼药台与暖色窗纸透出灯火。",
  },
});
