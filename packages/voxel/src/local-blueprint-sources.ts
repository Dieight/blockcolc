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
  // --- Traveller's Atlas (远行图志 · 30 套系 150 建筑 + 30 每日奖励) ---
  "徽州雨巷·墨香印坊.litematic": {
    category: "building", id: "builtin-local-atlas-huizhou-ink-press",
    description: "层叠马头墙围着两层木窗，檐下晾着新刻的印版。",
  },
  "徽州雨巷·听雨廊桥.litematic": {
    category: "building", id: "builtin-local-atlas-huizhou-rain-bridge",
    description: "双拱托起木廊，桥心的重檐亭正好能避雨。",
  },
  "徽州雨巷·半月茶庭.litematic": {
    category: "building", id: "builtin-local-atlas-huizhou-lunar-court",
    description: "白墙开一扇月洞门，迎面是樱花和映着天光的小池。",
  },
  "徽州雨巷·青砖书院.litematic": {
    category: "building", id: "builtin-local-atlas-huizhou-bluebrick-academy",
    description: "四水归堂围出青石天井，马头墙下隐着两层藏书回廊。",
  },
  "徽州雨巷·水榭戏台.litematic": {
    category: "building", id: "builtin-local-atlas-huizhou-water-opera-stage",
    description: "重檐戏台探出荷池，马头山墙映着水面灯影与雕栏。",
  },
  "徽州雨巷·石狮水缸.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-huizhou-stone-lion-vat",
    description: "白墙黛瓦小照壁前立着盛满清水的青石缸，角上挂一盏暖灯。",
  },
  "朱阙秋声·四时铜塔.litematic": {
    category: "building", id: "builtin-local-atlas-vermilion-season-spire",
    description: "四重碧瓦逐层收束，檐角悬灯，塔刹穿起金盘。",
  },
  "朱阙秋声·双鼓关.litematic": {
    category: "building", id: "builtin-local-atlas-vermilion-drum-pass",
    description: "两面大鼓守着石关，红木连廊横跨车马门。",
  },
  "朱阙秋声·朱门水殿.litematic": {
    category: "building", id: "builtin-local-atlas-vermilion-vermilion-pier",
    description: "朱门立在水面，穿过木栈道能看见满架青瓦。",
  },
  "朱阙秋声·观星铜阁.litematic": {
    category: "building", id: "builtin-local-atlas-vermilion-bronze-stargaze-loft",
    description: "白石高台托起朱柱重檐，阁顶铜仪在秋色里静指星野。",
  },
  "朱阙秋声·九曲听枫廊.litematic": {
    category: "building", id: "builtin-local-atlas-vermilion-maple-winding-corridor",
    description: "朱红游廊在水面折出九曲，尽头的八角亭正对着满枝红枫。",
  },
  "朱阙秋声·红柱石灯.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-vermilion-vermilion-stone-lantern",
    description: "朱红木架护着青瓦小顶，檐下暖灯照亮雕石灯座。",
  },
  "莲灯水市·椰叶双栈.litematic": {
    category: "building", id: "builtin-local-atlas-lotus-palm-lodges",
    description: "高脚竹屋一高一低，共用一条收货的栈道。",
  },
  "莲灯水市·灯船果摊.litematic": {
    category: "building", id: "builtin-local-atlas-lotus-lotus-barge",
    description: "金边翘首的木船载满瓜果，条纹船篷下挂着成对灯笼。",
  },
  "莲灯水市·金莲水塔.litematic": {
    category: "building", id: "builtin-local-atlas-lotus-lotus-spire",
    description: "鎏金塔心从层层莲座升起，四盏石灯悬在水边。",
  },
  "莲灯水市·织锦浮坊.litematic": {
    category: "building", id: "builtin-local-atlas-lotus-floating-loom-house",
    description: "临水高脚木坊挂满彩色织锦，长尾小船停在晒布栈道旁。",
  },
  "莲灯水市·双檐河庙.litematic": {
    category: "building", id: "builtin-local-atlas-lotus-riverside-shrine",
    description: "双层金边翘檐映在水面，莲座香台前泊着点亮河灯的木舟。",
  },
  "莲灯水市·荷灯小舟.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-lotus-lotus-lantern-skiff",
    description: "碧水托起一叶翘首木舟，船心盛放着发亮的金色莲花灯。",
  },
  "钴蓝海阶·蔚蓝圆顶.litematic": {
    category: "building", id: "builtin-local-atlas-cobalt-azure-domes",
    description: "石阶从蔚蓝水岸拾级而上，三座圆顶在崖顶错落相望。",
  },
  "钴蓝海阶·六叶风磨.litematic": {
    category: "building", id: "builtin-local-atlas-cobalt-aegean-mill",
    description: "六张米色帆围着木轴，旁边是覆满花枝的拱顶磨坊。",
  },
  "钴蓝海阶·阶上泳池.litematic": {
    category: "building", id: "builtin-local-atlas-cobalt-cliff-baths",
    description: "白屋沿海崖叠起，屋顶泳池与海水连成四层蓝。",
  },
  "钴蓝海阶·海岬小灯屋.litematic": {
    category: "building", id: "builtin-local-atlas-cobalt-cape-beacon-house",
    description: "白墙圆塔守着崖下船洞，蓝顶凉棚替海风留下一桌茶座。",
  },
  "钴蓝海阶·蓝门钟亭.litematic": {
    category: "building", id: "builtin-local-atlas-cobalt-cobalt-bell-arch",
    description: "三孔白石钟墙立在海阶尽头，蓝拱礼堂边攀着玫红花架。",
  },
  "钴蓝海阶·蓝陶花架.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-cobalt-cobalt-amphora-trellis",
    description: "白灰矮墙拱洞前摆着钴蓝大陶罐，花架上爬满玫红三角梅。",
  },
  "琉彩商道·孔雀穹门.litematic": {
    category: "building", id: "builtin-local-atlas-silk-peacock-iwan",
    description: "蓝绿穹顶和金线尖拱相互映衬，门前水渠通向两座细塔。",
  },
  "琉彩商道·水镜驿院.litematic": {
    category: "building", id: "builtin-local-atlas-silk-mirror-inn",
    description: "四个圆顶客房排在拱廊后，中央喷泉夹在两株椰树之间。",
  },
  "琉彩商道·香料篷市.litematic": {
    category: "building", id: "builtin-local-atlas-silk-spice-canopies",
    description: "染成茜红、孔蓝与橘黄的布篷垂在盛满香料的木桶上。",
  },
  "琉彩商道·琉璃钟塔.litematic": {
    category: "building", id: "builtin-local-atlas-silk-glazed-caravan-tower",
    description: "八角商道钟塔跨在驼队拱门上，青绿釉带在日光下泛着金边。",
  },
  "琉彩商道·星纹茶楼.litematic": {
    category: "building", id: "builtin-local-atlas-silk-star-tile-teahouse",
    description: "马蹄石拱围起孔雀蓝花砖，二层茶座俯瞰庭中水渠与椰影。",
  },
  "琉彩商道·孔雀水盆.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-silk-peacock-fountain-basin",
    description: "青绿与金线釉砖围出八角小喷泉，清泉从砂岩泉心汩汩涌出。",
  },
  "赤日高原·太阳祭台.litematic": {
    category: "building", id: "builtin-local-atlas-sunhigh-sol-temple",
    description: "彩带嵌进层层石台，朝阳从门楣后的金盘升起。",
  },
  "赤日高原·峡谷织桥.litematic": {
    category: "building", id: "builtin-local-atlas-sunhigh-woven-crossing",
    description: "两端岩台拉起一弯木桥，桥下缀着三色织穗。",
  },
  "赤日高原·织毯人家.litematic": {
    category: "building", id: "builtin-local-atlas-sunhigh-weavers-hamlet",
    description: "彩陶土屋沿坡散开，门前摊着刚下织机的斜纹地毯。",
  },
  "赤日高原·风笛石塔.litematic": {
    category: "building", id: "builtin-local-atlas-sunhigh-highland-flute-tower",
    description: "锥形赤石塔身开出细长风槽，高处悬着日轮铜饰与彩条挑台。",
  },
  "赤日高原·赤岩梯田仓.litematic": {
    category: "building", id: "builtin-local-atlas-sunhigh-terrace-grain-vault",
    description: "赤砂岩梯田绕着土坯谷仓逐层抬升，彩布棚下晾着新收的高原谷穗。",
  },
  "赤日高原·日纹织架.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-sunhigh-sun-loom-frame",
    description: "砂岩小台立着木质织布架，上面绷着一幅红金青彩条挂毯。",
  },
  "白石旧都·日轮柱殿.litematic": {
    category: "building", id: "builtin-local-atlas-marble-solarium",
    description: "白石柱列托着浅赭坡顶，三角山墙下嵌一枚日轮。",
  },
  "白石旧都·双层引水渠.litematic": {
    category: "building", id: "builtin-local-atlas-marble-twin-aqueduct",
    description: "大小两重拱券跨过河谷，顶部水槽把清水引往城中。",
  },
  "白石旧都·回声剧场.litematic": {
    category: "building", id: "builtin-local-atlas-marble-echo-theatre",
    description: "半圆形阶梯抱住红石舞台，观众席尽头环着一道拱廊。",
  },
  "白石旧都·月桂浴堂.litematic": {
    category: "building", id: "builtin-local-atlas-marble-laurel-thermae",
    description: "白石柱廊环抱一池碧水，三跨拱顶采光窗把天光落进浴厅。",
  },
  "白石旧都·凯旋石门.litematic": {
    category: "building", id: "builtin-local-atlas-marble-triumphal-marble-arch",
    description: "三拱白石凯旋门横跨大道，檐顶金桂雕饰迎着旧都长街。",
  },
  "白石旧都·白石日晷.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-marble-marble-sundial",
    description: "槽纹白石柱托起斜指晴空的金色晷针，石座刻着四方刻度。",
  },
  "鲸骨海岬·龙首长厅.litematic": {
    category: "building", id: "builtin-local-atlas-whale-dragon-hall",
    description: "盾牌列在长厅外墙，双龙从覆着青瓦的屋脊两端探头。",
  },
  "鲸骨海岬·绯帆远航.litematic": {
    category: "building", id: "builtin-local-atlas-whale-scarlet-sail",
    description: "红白风帆鼓了起来，船舷两侧的圆盾沿着龙骨一字排开。",
  },
  "鲸骨海岬·极昼烽屋.litematic": {
    category: "building", id: "builtin-local-atlas-whale-sunwatch",
    description: "四角燃着火盆，重叠的深色木檐一直收至屋顶的灯芯。",
  },
  "鲸骨海岬·峡湾熏鱼坊.litematic": {
    category: "building", id: "builtin-local-atlas-whale-fjord-smokehouse",
    description: "陡峭木檐压着石基熏房，高烟囱吐着暖意，码头木架晾满海鱼。",
  },
  "鲸骨海岬·鲸骨船坞.litematic": {
    category: "building", id: "builtin-local-atlas-whale-whalebone-boathouse",
    description: "洁白鲸肋拱撑起深木船坞，滑道直通寒海，壁上悬着红白圆盾。",
  },
  "鲸骨海岬·符文火盆.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-whale-runic-brazier-stone",
    description: "苔石符文立碑旁架起黑铁暖炉，橘红炉火在海风里静静跳动。",
  },
  "郁金运河·三色山墙.litematic": {
    category: "building", id: "builtin-local-atlas-tulip-canal-houses",
    description: "窄面砖楼沿运河并肩而立，白色阶梯山墙探出吊货横梁。",
  },
  "郁金运河·郁金风车.litematic": {
    category: "building", id: "builtin-local-atlas-tulip-tulip-mill",
    description: "斜张的四叶风车迎着花田，腰际一圈木栈台可供眺望。",
  },
  "郁金运河·球根温室.litematic": {
    category: "building", id: "builtin-local-atlas-tulip-bulb-conservatory",
    description: "三跨玻璃拱顶连成花房，铜绿肋架间种着成排花苗。",
  },
  "郁金运河·奶酪秤房.litematic": {
    category: "building", id: "builtin-local-atlas-tulip-cheese-weigh-house",
    description: "红砖山墙下是敞开的石拱秤厅，金黄圆奶酪整排堆在运河石阶旁。",
  },
  "郁金运河·吊桥花市.litematic": {
    category: "building", id: "builtin-local-atlas-tulip-drawbridge-flower-market",
    description: "白色木吊桥高高架过运河，桥头彩篷花摊摆满各色郁金香。",
  },
  "郁金运河·郁金花车.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-tulip-tulip-handcart",
    description: "双轮木花车停在红砖路边，车斗里挤满红黄粉三色郁金香。",
  },
  "榛果小镇·两顶旅店.litematic": {
    category: "building", id: "builtin-local-atlas-hazel-hazel-inn",
    description: "高低山墙一红一青，外挑的客房替楼下的临街小酒馆遮雨。",
  },
  "榛果小镇·河轮磨坊.litematic": {
    category: "building", id: "builtin-local-atlas-hazel-water-mill",
    description: "木水轮挂在砖瓦磨坊旁，八片水斗贴着溪面。",
  },
  "榛果小镇·榛果报时楼.litematic": {
    category: "building", id: "builtin-local-atlas-hazel-hazel-clock",
    description: "深木交叉撑托起三层钟楼，金色轴心嵌在象牙色表面。",
  },
  "榛果小镇·石炉面包坊.litematic": {
    category: "building", id: "builtin-local-atlas-hazel-hearth-bakery",
    description: "半木结构角楼外砌着圆肚砖炉，烟囱冒暖，条纹檐下飘着麦香。",
  },
  "榛果小镇·橡木邮驿.litematic": {
    category: "building", id: "builtin-local-atlas-hazel-oak-post-station",
    description: "双坡深木山墙探出铁艺钟牌，门廊停着信车，二楼花台垂满绿藤。",
  },
  "榛果小镇·榛果信箱.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-hazel-hazelnut-postbox",
    description: "深木人字小檐护着乡村木信箱，柱侧挑着一盏暖灯和一盆蕨。",
  },
  "鸢尾王庭·鸢尾行宫.litematic": {
    category: "building", id: "builtin-local-atlas-iris-iris-palace",
    description: "五顶蓝锥塔错落在浅色石墙之上，矢车菊铺满门前庭院。",
  },
  "鸢尾王庭·玫瑰花窗堂.litematic": {
    category: "building", id: "builtin-local-atlas-iris-rose-window",
    description: "铜色辐条把紫红圆窗分成八瓣，石质飞扶壁排在长厅两侧。",
  },
  "鸢尾王庭·四季迷园.litematic": {
    category: "building", id: "builtin-local-atlas-iris-court-garden",
    description: "双排树篱绕着池中石灯，穿过对称小径便是铜顶花房。",
  },
  "鸢尾王庭·蓝顶橘园.litematic": {
    category: "building", id: "builtin-local-atlas-iris-azure-orangery",
    description: "高挑拱窗将阳光迎进石廊，皇家蓝孟莎顶下排满盆栽橘树。",
  },
  "鸢尾王庭·天鹅喷泉亭.litematic": {
    category: "building", id: "builtin-local-atlas-iris-swan-fountain-pavilion",
    description: "八角蓝顶凉亭立于水池中央，白石天鹅与修剪树篱映着金尖。",
  },
  "鸢尾王庭·鸢尾花坛.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-iris-iris-parterre-urn",
    description: "修剪齐整的绿篱框住雕石花瓶，满丛蓝紫矢车菊向阳绽放。",
  },
  "黄铜制造局·锯齿纺织厂.litematic": {
    category: "building", id: "builtin-local-atlas-brass-sawtooth-shed",
    description: "三跨锯齿顶朝同一侧采光，红砖烟囱上绕着白石箍。",
  },
  "黄铜制造局·齿轮铸坊.litematic": {
    category: "building", id: "builtin-local-atlas-brass-cog-foundry",
    description: "两枚裸露的大铜齿轮咬合在墙外，管线沿屋面折返。",
  },
  "黄铜制造局·铜绿蓄水场.litematic": {
    category: "building", id: "builtin-local-atlas-brass-copper-tanks",
    description: "三只铜罐用折角管相连，检修梯沿罐壁爬到顶灯。",
  },
  "黄铜制造局·气压钟楼.litematic": {
    category: "building", id: "builtin-local-atlas-brass-barometer-clock-tower",
    description: "红砖铜管缠绕高耸气压表盘，铁艺栈梯沿锅炉房直上蒸汽穹顶。",
  },
  "黄铜制造局·蒸汽吊运栈.litematic": {
    category: "building", id: "builtin-local-atlas-brass-steam-crane-depot",
    description: "高大黄铜龙门吊跨过砖拱货栈，吊钩正稳稳悬起木箱与锅炉管件。",
  },
  "黄铜制造局·黄铜压力表.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-brass-brass-pressure-gauge",
    description: "铜管弯折连向石基阀门，高处的发光玻璃表盘正读着蒸汽气压。",
  },
  "远方专列·南站候车厅.litematic": {
    category: "building", id: "builtin-local-atlas-express-last-platform",
    description: "砖砌拱窗与铜顶钟楼俯对着双轨，站台雨棚透进一排灯光。",
  },
  "远方专列·黑金机车.litematic": {
    category: "building", id: "builtin-local-atlas-express-brass-express",
    description: "两支烟囱、铆铜锅炉与红色排障器拼成一台老蒸汽机车。",
  },
  "远方专列·红弧铁路桥.litematic": {
    category: "building", id: "builtin-local-atlas-express-vermilion-viaduct",
    description: "朱红钢梁从四个石墩上弯起，细长斜撑托住铁轨。",
  },
  "远方专列·餐车休息亭.litematic": {
    category: "building", id: "builtin-local-atlas-express-dining-car-lounge",
    description: "墨绿镶金老餐车停靠石砌月台，暖黄车窗旁摆着露天咖啡座与站台钟。",
  },
  "远方专列·信号扳道塔.litematic": {
    category: "building", id: "builtin-local-atlas-express-signal-switch-tower",
    description: "红砖信号塔俯瞰双股铁轨，高空红白臂板正向来车打着通行灯号。",
  },
  "远方专列·铁道信号灯.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-express-railway-semaphore",
    description: "黑白铁柱高高探出红金臂板，灯箱亮着准备发车的暖绿信号。",
  },
  "不夜都会·流金影院.litematic": {
    category: "building", id: "builtin-local-atlas-metro-gilded-screen",
    description: "扇形金饰从酒红灯箱上绽开，一条红毯把观众引向放映厅。",
  },
  "不夜都会·鎏金天际线.litematic": {
    category: "building", id: "builtin-local-atlas-metro-gilt-tower",
    description: "层层退台把蓝绿窗带收成一根金针，塔顶留着一盏夜灯。",
  },
  "不夜都会·环波电台.litematic": {
    category: "building", id: "builtin-local-atlas-metro-airwave-radio",
    description: "三道环窗绕过转角，屋顶的桁架天线朝夜空伸展。",
  },
  "不夜都会·黄金穹顶银行.litematic": {
    category: "building", id: "builtin-local-atlas-metro-gilded-dome-bank",
    description: "高耸金框拱门守着黑石柱廊，八瓣鎏金穹顶在都会夜色里熠熠生辉。",
  },
  "不夜都会·爵士转角厅.litematic": {
    category: "building", id: "builtin-local-atlas-metro-jazz-corner-hall",
    description: "流线型弧角立面嵌着竖向金肋，挑出雨棚与蓝绿灯带点亮爵士夜色。",
  },
  "不夜都会·鎏金路灯钟.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-metro-artdeco-street-clock",
    description: "黑石金肋柱顶着四面老式街钟，钟顶明珠在夜色里泛着清光。",
  },
  "日落公路·薄荷汽水馆.litematic": {
    category: "building", id: "builtin-local-atlas-sunset-mint-diner",
    description: "薄荷色餐馆撑着红白雨篷，路旁的圆招牌比屋顶还高。",
  },
  "日落公路·赤线加油站.litematic": {
    category: "building", id: "builtin-local-atlas-sunset-redline-fuel",
    description: "猩红大檐探向公路，四台白面油泵在檐下排开。",
  },
  "日落公路·粉霞旅社.litematic": {
    category: "building", id: "builtin-local-atlas-sunset-palm-motel",
    description: "两层粉墙客房面向小泳池，蓝绿色阳台绕到棕榈树下。",
  },
  "日落公路·仙人掌修车铺.litematic": {
    category: "building", id: "builtin-local-atlas-sunset-cactus-auto-garage",
    description: "蝴蝶展翼屋顶罩住两座敞开修车间，屋顶巨型轮胎牌旁立着高大仙人掌。",
  },
  "日落公路·露天电影屏.litematic": {
    category: "building", id: "builtin-local-atlas-sunset-drivein-cinema",
    description: "巨幅复古银幕面向沙地车位，霓虹招牌塔与红白小卖部亮起落日彩灯。",
  },
  "日落公路·霓虹路牌柱.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-sunset-sunset-route-sign",
    description: "薄荷粉红复古路牌斜指公路远方，柱脚守着一株小小的沙漠仙人掌。",
  },
  "清水与松·溪上叠居.litematic": {
    category: "building", id: "builtin-local-atlas-concrete-cascade-house",
    description: "白色楼板错层悬挑，脚下的溪流从石坎跌进前院。",
  },
  "清水与松·层林图书馆.litematic": {
    category: "building", id: "builtin-local-atlas-concrete-terrace-library",
    description: "混凝土书廊在空中交叠，三棵树从屋顶阅览花园长出来。",
  },
  "清水与松·沙丘弧廊.litematic": {
    category: "building", id: "builtin-local-atlas-concrete-dune-vault",
    description: "两道奶白色筒拱半埋在沙地里，深色落地窗映着小水池。",
  },
  "清水与松·光井美术馆.litematic": {
    category: "building", id: "builtin-local-atlas-concrete-lightwell-gallery",
    description: "交错白灰体块切出锯齿天光井，凌空石梯跨过镜面水庭通往展厅。",
  },
  "清水与松·松林茶室.litematic": {
    category: "building", id: "builtin-local-atlas-concrete-pine-concrete-teahouse",
    description: "大幅清水混凝土平顶凌空悬挑，落地窗外是白砾石枯山水与青松。",
  },
  "清水与松·清水石灯凳.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-concrete-concrete-garden-bench",
    description: "悬挑清水长凳静靠浅灰石灯柱，一株小青松落在一旁砾石上。",
  },
  "白帆未来港·三帆音乐厅.litematic": {
    category: "building", id: "builtin-local-atlas-whitesail-three-sails",
    description: "三片白色风帆向海风弯折，青色幕墙从海面一直伸到帆尖。",
  },
  "白帆未来港·倾斜琴桥.litematic": {
    category: "building", id: "builtin-local-atlas-whitesail-harp-span",
    description: "单侧斜塔将五道琴弦拉过水面，冷光路灯勾出桥面。",
  },
  "白帆未来港·双轨云庭.litematic": {
    category: "building", id: "builtin-local-atlas-whitesail-sky-loop",
    description: "两座弧形塔楼在空中以环形花园相接，楼间留出透光的中庭。",
  },
  "白帆未来港·螺旋灯塔港.litematic": {
    category: "building", id: "builtin-local-atlas-whitesail-helix-harbor-beacon",
    description: "两道纯白螺旋带绕着青光玻璃芯盘旋而上，栈桥尽头泊着未来感港灯。",
  },
  "白帆未来港·浮翼渡轮站.litematic": {
    category: "building", id: "builtin-local-atlas-whitesail-wing-ferry-terminal",
    description: "海鸥展翼般的白色弧顶悬于碧水之上，斜向青色幕墙迎向登船栈桥。",
  },
  "白帆未来港·白帆风向标.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-whitesail-whitesail-wind-sculpture",
    description: "纯白与青色弧帆在发光水环上轻巧扭转，替港湾指示着海风方向。",
  },
  "午夜星社·弯月塔.litematic": {
    category: "building", id: "builtin-local-atlas-starclub-crescent-hat",
    description: "歪歪的紫色尖帽擎着一弯金月，林下两盏蓝灯指向塔门。",
  },
  "午夜星社·环星仪.litematic": {
    category: "building", id: "builtin-local-atlas-starclub-brass-orrery",
    description: "四道相互倾斜的铜环环绕金色星核，彩色行星镶在轨道上。",
  },
  "午夜星社·羽笔星册.litematic": {
    category: "building", id: "builtin-local-atlas-starclub-quill-folio",
    description: "巨书摊开在木座上，红书签垂出纸沿，青色羽笔斜插在墨水瓶里。",
  },
  "午夜星社·秘药温室阁.litematic": {
    category: "building", id: "builtin-local-atlas-starclub-elixir-conservatory",
    description: "尖拱黑石肋架撑起深紫琉璃花房，月光花丛与铜釜在幽蓝星火中微亮。",
  },
  "午夜星社·星镜观象台.litematic": {
    category: "building", id: "builtin-local-atlas-starclub-star-mirror-observatory",
    description: "紫黑穹顶沿中缝敞开，鎏金望远镜探向星幕，露台嵌着星芒铜纹。",
  },
  "午夜星社·星象路灯.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-starclub-celestial-orrery-lamp",
    description: "微弯的黑铁铜柱挑起一弯金月，下方悬着泛着幽蓝星光的魂灯。",
  },
  "伞下微光·红菇邮局.litematic": {
    category: "building", id: "builtin-local-atlas-mycelium-mushroom-post-under-winecap",
    description: "白斑落在酒红色伞盖上，石头小径从门口钻进苔丛。",
  },
  "伞下微光·苔铃驿站.litematic": {
    category: "building", id: "builtin-local-atlas-mycelium-mossbell-mushroom-wayhouse",
    description: "青绿菌伞垂下宽檐，蕨叶从水边一直长到驿站门口。",
  },
  "伞下微光·琥珀灯菇.litematic": {
    category: "building", id: "builtin-local-atlas-mycelium-amber-glow-fungus-observatory",
    description: "琥珀色巨伞下亮着一圈暖灯，低处的小菇也被照亮。",
  },
  "伞下微光·菌丝酿蜜坊.litematic": {
    category: "building", id: "builtin-local-atlas-mycelium-mycelium-meadery",
    description: "层叠金黄耳菌与宽檐巨伞罩住木桶工坊，铜锅与琥珀灯光藏在苔丛间。",
  },
  "伞下微光·双伞茶菇屋.litematic": {
    category: "building", id: "builtin-local-atlas-mycelium-twin-cap-teahouse",
    description: "一高一矮两朵紫奶油色菌伞以木索桥相连，伞下暖灯映着苔石茶台。",
  },
  "伞下微光·微光三菇簇.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-mycelium-glow-mushroom-cluster",
    description: "三朵红斑、琥珀与发光小菇挤在苔藓土丘上，旁生一丛林蕨。",
  },
  "糖霜巴洛克·莓粉烤坊.litematic": {
    category: "building", id: "builtin-local-atlas-baroque-rose-frost-arcade-bakery",
    description: "烤坊有浅粉色的拱廊，屋顶挤满了奶油和糖果。",
  },
  "糖霜巴洛克·奶油王堡.litematic": {
    category: "building", id: "builtin-local-atlas-baroque-seven-tier-cream-castle",
    description: "草莓色尖塔围着奶油城堡，玻璃窗下藏着宴会厅。",
  },
  "糖霜巴洛克·樱桃杯屋.litematic": {
    category: "building", id: "builtin-local-atlas-baroque-cloud-frost-cupcake-house",
    description: "一颗樱桃落在糖霜中央，纸杯的褶边成了屋墙。",
  },
  "糖霜巴洛克·马卡龙甜品塔.litematic": {
    category: "building", id: "builtin-local-atlas-baroque-macaron-dessert-tower",
    description: "四层马卡龙色圆饼叠成奶油高塔，糖霜花边阳台绕着拱门甜品店。",
  },
  "糖霜巴洛克·华夫钟楼亭.litematic": {
    category: "building", id: "builtin-local-atlas-baroque-waffle-clock-pavilion",
    description: "格纹华夫饼墙面垂下粉白糖浆屋檐，甜筒尖顶下嵌着彩糖报时钟。",
  },
  "糖霜巴洛克·糖果旋转柱.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-baroque-candy-swirl-lamp",
    description: "红白螺旋糖杖柱顶着奶油草莓纸杯灯，甜滋滋地亮在街角。",
  },
  "精灵树庭·树心议厅.litematic": {
    category: "building", id: "builtin-local-atlas-elftree-hollow-heart-tree-hall",
    description: "树洞口通向议事厅，枝头亮着一串小灯。",
  },
  "精灵树庭·三枝客栈.litematic": {
    category: "building", id: "builtin-local-atlas-elftree-three-bough-elf-inn",
    description: "树干分出三枝，每枝都托着一间带阳台的客房。",
  },
  "精灵树庭·月台根桥.litematic": {
    category: "building", id: "builtin-local-atlas-elftree-rootbridge-canopy-home",
    description: "两棵古树的根须搭成一座桥，通往树冠上的小屋。",
  },
  "精灵树庭·花冠观月亭.litematic": {
    category: "building", id: "builtin-local-atlas-elftree-blossom-moon-gazebo",
    description: "盘旋木梯绕着古樱树干攀上枝桠，半空洁白圆亭在花冠间悬满星灯。",
  },
  "精灵树庭·藤瀑树书阁.litematic": {
    category: "building", id: "builtin-local-atlas-elftree-vinefall-tree-archive",
    description: "两株古树间架起尖窗木书阁，花叶如瀑垂落到树根下的清泉拱洞。",
  },
  "精灵树庭·树灵提灯柱.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-elftree-elven-lantern-bough",
    description: "生满青苔的橡木枝弯成柔美弧线，在花泉上方挑起一盏林间提灯。",
  },
  "地底晶脉·蓝晶议会.litematic": {
    category: "building", id: "builtin-local-atlas-crystal-blue-geode-council",
    description: "石头议事厅围着蓝色天窗，晶簇从岩层里冒出头。",
  },
  "地底晶脉·紫晶市集.litematic": {
    category: "building", id: "builtin-local-atlas-crystal-violet-crystal-market-dome",
    description: "紫色晶柱立在摊位之间，头顶是透光的穹顶。",
  },
  "地底晶脉·地火疗院.litematic": {
    category: "building", id: "builtin-local-atlas-crystal-ember-vein-sanatorium",
    description: "橙红矿脉沿着疗养院的外墙延伸，照亮一排长窗。",
  },
  "地底晶脉·晶簇锻炉坊.litematic": {
    category: "building", id: "builtin-local-atlas-crystal-crystal-forge-hall",
    description: "青蓝巨晶从黑岩锻坊中破顶而出，黄铜风箱与熔金火槽照亮矿道。",
  },
  "地底晶脉·棱镜垂灯殿.litematic": {
    category: "building", id: "builtin-local-atlas-crystal-prism-chandelier-vault",
    description: "交错紫青晶拱围成地下圣堂，中央垂落的发光棱镜映在镜石地面上。",
  },
  "地底晶脉·双色晶簇墩.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-crystal-twin-crystal-geode",
    description: "深板岩矿石裂开一簇青蓝与玫紫水晶，在洞窟暗处自发微光。",
  },
  "浮空工坊·赤铜巡云艇.litematic": {
    category: "building", id: "builtin-local-atlas-skycraft-copper-cloud-patrol",
    description: "赤铜飞艇停在系泊架上，一排舷窗对着云层。",
  },
  "浮空工坊·云务塔.litematic": {
    category: "building", id: "builtin-local-atlas-skycraft-gearcloud-control-tower",
    description: "齿轮状观景台围着圆塔，顶层玻璃舱负责引航。",
  },
  "浮空工坊·双囊栈桥.litematic": {
    category: "building", id: "builtin-local-atlas-skycraft-twin-balloon-airship-pier",
    description: "双气囊之间架着一座玻璃舱，木桁架连到候船楼。",
  },
  "浮空工坊·螺旋桨灯塔.litematic": {
    category: "building", id: "builtin-local-atlas-skycraft-propeller-sky-beacon",
    description: "赤铜流线塔身托起巨型四叶木旋翼，玻璃航标球在云台之上闪着暖光。",
  },
  "浮空工坊·风帆浮艇坞.litematic": {
    category: "building", id: "builtin-local-atlas-skycraft-sky-skiff-shipyard",
    description: "云朵船台托着展翼赤铜飞艇，黄铜吊臂与木桁架环绕整座空中船坞。",
  },
  "浮空工坊·迷你热气球.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-skycraft-mini-hotair-balloon",
    description: "橘白条纹小气球用四根细索系在铜木吊篮上，正微微浮离地台。",
  },
  "深海科考·蓝鲸潜艇.litematic": {
    category: "building", id: "builtin-local-atlas-abyss-bluewhale-deep-sub",
    description: "蓝鲸号靠在海床支架上，前舱开了一面弧形观察窗。",
  },
  "深海科考·海沟观测站.litematic": {
    category: "building", id: "builtin-local-atlas-abyss-trench-dome-observatory",
    description: "短廊把四座透明观测舱连到中央气闸。",
  },
  "深海科考·螺潮实验舱.litematic": {
    category: "building", id: "builtin-local-atlas-abyss-nautilus-tide-lab",
    description: "观察廊沿螺壳弯曲，在尾部绕出一圈推进器。",
  },
  "深海科考·深潜机械坞.litematic": {
    category: "building", id: "builtin-local-atlas-abyss-bathysphere-dock",
    description: "明黄深潜球悬在海底龙门架间，独眼观察窗与机械臂正准备下潜科考。",
  },
  "深海科考·水母生态穹.litematic": {
    category: "building", id: "builtin-local-atlas-abyss-jellyfish-biodome",
    description: "透明深海生态穹顶立在礁石支架上，中央发光水母在蓝水柱中轻盈舒展。",
  },
  "深海科考·深海声呐浮标.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-abyss-abyssal-sonar-buoy",
    description: "明黄青铜浮标立在珊瑚礁盘上，发光声呐窗正朝深海发射微光。",
  },
  "月面前哨·银环温室.litematic": {
    category: "building", id: "builtin-local-atlas-lunar-silver-ring-greenhouse",
    description: "银白色舱体环抱玻璃温室，一条坡道通往月面。",
  },
  "月面前哨·静海着陆舱.litematic": {
    category: "building", id: "builtin-local-atlas-lunar-stillsea-lander-court",
    description: "四足着陆架下立着挡尘墙，舱内还亮着返航灯。",
  },
  "月面前哨·陨坑天线站.litematic": {
    category: "building", id: "builtin-local-atlas-lunar-crater-antenna-habitat",
    description: "天线盘朝向月夜，居住舱就藏在半圈陨坑里。",
  },
  "月面前哨·月面漫游库.litematic": {
    category: "building", id: "builtin-local-atlas-lunar-lunar-rover-garage",
    description: "银白弧顶充气车库敞开气闸门，六轮金白漫游车正顺着坡道驶向月面。",
  },
  "月面前哨·双穹科学塔.litematic": {
    category: "building", id: "builtin-local-atlas-lunar-twin-dome-lab-tower",
    description: "上下两座银白生态穹顶由升降桁架相连，双翼深蓝太阳帆迎着月光展开。",
  },
  "月面前哨·月面信标车.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-lunar-mini-lunar-rover",
    description: "银白四轮小探测车停在月尘坡上，斜张深蓝太阳翼与信号天线。",
  },
  "折纸动物馆·纸鹤旅舍.litematic": {
    category: "building", id: "builtin-local-atlas-origami-folded-crane-wing-inn",
    description: "纸鹤把翅膀折成屋顶，一排小窗沿着折痕展开。",
  },
  "折纸动物馆·赤狐书屋.litematic": {
    category: "building", id: "builtin-local-atlas-origami-amber-origami-fox-library",
    description: "两只尖耳立在屋脊上，狐狸尾巴顺势搭成挑檐。",
  },
  "折纸动物馆·青鸮藏书阁.litematic": {
    category: "building", id: "builtin-local-atlas-origami-blue-paper-owl-archive",
    description: "猫头鹰的两只圆眼是阁楼的窗，翅膀撑起门廊。",
  },
  "折纸动物馆·翠蛙水亭.litematic": {
    category: "building", id: "builtin-local-atlas-origami-origami-frog-pavilion",
    description: "棱角分明的折纸青蛙蹲在荷叶水台上，金白双目天窗照亮蛙口拱门。",
  },
  "折纸动物馆·白兔花茶馆.litematic": {
    category: "building", id: "builtin-local-atlas-origami-origami-rabbit-teahouse",
    description: "洁白折纸长耳高高立在屋顶露台两侧，粉红鼻尖与蓬尾拼出温柔茶馆。",
  },
  "折纸动物馆·折纸千纸鹤.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-origami-origami-mini-crane",
    description: "洁白折纸千纸鹤在深灰展台上展开双翼，金边尾羽轻巧翘起。",
  },
  "巨人文具铺·铅笔公寓.litematic": {
    category: "building", id: "builtin-local-atlas-stationery-graphite-pencil-apartments",
    description: "一支削好的铅笔立在街角，每一圈窗后都是公寓。",
  },
  "巨人文具铺·翻页图书馆.litematic": {
    category: "building", id: "builtin-local-atlas-stationery-open-book-grand-library",
    description: "两页厚书摊成弧形屋顶，一道红色书签垂在阅览室门前。",
  },
  "巨人文具铺·墨水邮局.litematic": {
    category: "building", id: "builtin-local-atlas-stationery-inkwell-letter-house",
    description: "鼓起的墨水瓶里藏着邮局，长羽笔停在收信处。",
  },
  "巨人文具铺·卷笔刀工坊.litematic": {
    category: "building", id: "builtin-local-atlas-stationery-sharpener-workshop",
    description: "黄铜青釉卷笔刀化身手工工坊，卷曲木屑彩带顺着门廊铺成遮阳檐。",
  },
  "巨人文具铺·胶带唱片屋.litematic": {
    category: "building", id: "builtin-local-atlas-stationery-tape-dispenser-shop",
    description: "朱红胶带座裹着巨大透光胶卷中庭，拉出的胶带长弧化作街角雨棚。",
  },
  "巨人文具铺·巨型橡皮印章.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-stationery-giant-desk-stamp",
    description: "车圆深木手柄的橡皮印章斜靠在朱红印泥盒旁，像刚盖完邮戳。",
  },
  "汽笛游园会·旋转木马.litematic": {
    category: "building", id: "builtin-local-atlas-fairground-red-white-merry-go-round",
    description: "红白条纹棚下摆着木马和彩灯，售票亭就在入口。",
  },
  "汽笛游园会·月轮乐园.litematic": {
    category: "building", id: "builtin-local-atlas-fairground-moonwheel-midway",
    description: "一圈彩色座舱围着轮轴，最高处能望见整座乐园。",
  },
  "汽笛游园会·云车站.litematic": {
    category: "building", id: "builtin-local-atlas-fairground-whistle-cloud-coaster-station",
    description: "木轨绕过汽笛塔，黄色座车在起伏的轨道下排成一列。",
  },
  "汽笛游园会·热气球飞椅塔.litematic": {
    category: "building", id: "builtin-local-atlas-fairground-balloon-swing-tower",
    description: "红白格纹热气球顶托起高耸飞椅柱，八只彩色吊椅绕着售票圆台飞旋。",
  },
  "汽笛游园会·魔术马戏帐.litematic": {
    category: "building", id: "builtin-local-atlas-fairground-bigtop-circus-tent",
    description: "红白条纹大帐撑起金色旗杆，拱形舞台门头与爆米花亭点亮游园夜晚。",
  },
  "汽笛游园会·游园爆米花车.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-fairground-fairground-popcorn-cart",
    description: "红白条纹棚下的玻璃小推车盛满金黄爆米花，车轮静停在石板路边。",
  },
  "贝壳王国·珍珠双瓣宫.litematic": {
    category: "building", id: "builtin-local-atlas-seashell-pearl-clamshell-palace",
    description: "两片贝壳张开成扇形宫顶，中央藏着珍珠厅。",
  },
  "贝壳王国·珊瑚议庭.litematic": {
    category: "building", id: "builtin-local-atlas-seashell-stag-coral-court",
    description: "红珊瑚在窗前分叉，围住一座八角大厅。",
  },
  "贝壳王国·螺号灯塔.litematic": {
    category: "building", id: "builtin-local-atlas-seashell-conch-beacon-home",
    description: "红白相间的螺旋塔一直绕到顶层灯室。",
  },
  "贝壳王国·海葵玻璃殿.litematic": {
    category: "building", id: "builtin-local-atlas-seashell-anemone-glass-hall",
    description: "粉橘海葵触手环绕玻璃海殿向上舒展，指尖捧着发亮的海灯明珠。",
  },
  "贝壳王国·海星音乐台.litematic": {
    category: "building", id: "builtin-local-atlas-seashell-starfish-bandstand",
    description: "五角珊瑚海星平铺在碧蓝潮池上，中央珍珠贝壳音棚迎向海风回响。",
  },
  "贝壳王国·珍珠贝灯座.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-seashell-pearl-shell-lamp",
    description: "微张的粉白扇贝壳躺在细沙潮边，壳心捧着一颗发亮的大海珠。",
  },
  "霓虹夜埠·雨幕大厦.litematic": {
    category: "building", id: "builtin-local-atlas-neonport-rainveil-pixel-tower",
    description: "紫蓝色塔楼错层挑出，霓虹招牌照亮街角。",
  },
  "霓虹夜埠·夜航面馆.litematic": {
    category: "building", id: "builtin-local-atlas-neonport-neon-noodle-pagoda",
    description: "面馆藏在青紫色挑檐下，屋顶灯笼照着归路。",
  },
  "霓虹夜埠·回路车站.litematic": {
    category: "building", id: "builtin-local-atlas-neonport-circuit-loop-transit-hall",
    description: "环形轨道从候车厅上方穿过，小列车正要进站。",
  },
  "霓虹夜埠·霓虹唱片楼.litematic": {
    category: "building", id: "builtin-local-atlas-neonport-neon-vinyl-arcade",
    description: "黑石街角楼悬着巨幅品红黑胶霓虹牌，外挂铁梯与青蓝灯箱照亮雨夜。",
  },
  "霓虹夜埠·雨巷天桥市.litematic": {
    category: "building", id: "builtin-local-atlas-neonport-skybridge-night-market",
    description: "两座黑石窄楼间架起青光玻璃天桥，楼下窄巷挤满暖灯食摊与霓虹竖牌。",
  },
  "霓虹夜埠·霓虹贩卖机.litematic": {
    category: "daily-reward", id: "builtin-local-atlas-neonport-neon-vending-kiosk",
    description: "黑石窄机顶着青粉霓虹招牌，雨棚下透出整排彩色饮品橱窗光。",
  },
});
