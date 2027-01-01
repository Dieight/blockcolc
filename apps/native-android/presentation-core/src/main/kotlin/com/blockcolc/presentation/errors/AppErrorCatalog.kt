package com.blockcolc.presentation.errors

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class AppErrorDomain(val prefix: String) {
    WORLD("WLD"),
    BLUEPRINT("BP"),
    STORAGE("STO"),
    DOMAIN("DOM"),
    CLOUD("CLD"),
    RESOURCE("RES"),
    AUDIO("AUD"),
    WEATHER("WTH"),
    UPDATE("UPD"),
}

/**
 * Unified, bilingual error catalog for Blockcolc.
 *
 * Every user-facing error carries:
 * 1. A stable diagnostic tag `[ERR-<DOM>-<REASON>]` for rapid triage.
 * 2. A clear plain-language cause (`zhCause` / `enCause`).
 * 3. A concrete recovery step (`zhAction` / `enAction`).
 *
 * Raw exception messages, stack traces, file paths, and internal class names
 * never cross this boundary.
 */
enum class AppErrorCode(
    val tag: String,
    val domain: AppErrorDomain,
    val zhCause: String,
    val zhAction: String,
    val enCause: String,
    val enAction: String,
) {
    // --- World / 3D Rendering (WLD) ---
    WORLD_OOM(
        "ERR-WLD-OOM", AppErrorDomain.WORLD,
        "设备可用内存不足，无法加载当前 3D 世界。",
        "可切换为纸雕画质、关闭外部材质包或清理后台后重试。",
        "Not enough memory to load the 3D world.",
        "Try Paper quality, switch to built-in textures, or close background apps and retry.",
    ),
    WORLD_SCENE_BUDGET(
        "ERR-WLD-BUDGET", AppErrorDomain.WORLD,
        "当前存档场景超出了图形渲染负载上限。",
        "可切换为纸雕画质或切回原创材质以降低负载后重试。",
        "This settlement exceeds the active 3D scene graphics budget.",
        "Switch to Paper quality or built-in textures to reduce load and retry.",
    ),
    WORLD_RESOURCE_PACK(
        "ERR-WLD-PACK", AppErrorDomain.WORLD,
        "当前材质包资源读取或贴图合并失败。",
        "请切回方块钟原创材质，或在设置中重新导入材质包。",
        "The active resource pack could not be loaded or packed.",
        "Switch back to built-in textures or re-import the pack in Settings.",
    ),
    WORLD_BLUEPRINT_INVALID(
        "ERR-WLD-BP", AppErrorDomain.WORLD,
        "部分建筑蓝图数据异常，未能完成场景拼装。",
        "请重试加载，或在备份中核对最近的蓝图导入记录。",
        "A building blueprint could not be prepared for the scene.",
        "Retry loading, or check recently imported blueprints and backups.",
    ),
    WORLD_GPU_INIT(
        "ERR-WLD-GPU-INIT", AppErrorDomain.WORLD,
        "图形引擎初始化失败。",
        "请重试，或切换为纸雕画质后再试。",
        "The graphics engine could not be initialized.",
        "Retry, or switch to Paper quality in Settings.",
    ),
    WORLD_GPU_SURFACE(
        "ERR-WLD-GPU-SURF", AppErrorDomain.WORLD,
        "画面渲染表面已断开或尺寸切换失败。",
        "请点击重试恢复世界画面。",
        "The display surface disconnected or failed to resize.",
        "Tap Retry to restore the world view.",
    ),
    WORLD_GPU_UPDATE(
        "ERR-WLD-GPU-UPD", AppErrorDomain.WORLD,
        "3D 场景资源上传到显卡时中断，任务数据已保留。",
        "请点击重试，若反复出现可切换纸雕画质。",
        "Uploading the 3D scene to the GPU was interrupted; your data is safe.",
        "Tap Retry, or switch to Paper quality if this persists.",
    ),
    WORLD_GPU_TIMEOUT(
        "ERR-WLD-GPU-TIME", AppErrorDomain.WORLD,
        "图形渲染响应超时（存档或建筑较复杂）。",
        "请点击重试，或切换纸雕画质以加快加载。",
        "Graphics rendering timed out while preparing this large scene.",
        "Tap Retry, or switch to Paper quality for faster loading.",
    ),
    WORLD_GPU_FENCE(
        "ERR-WLD-GPU-FENCE", AppErrorDomain.WORLD,
        "图形同步围栏异常中断。",
        "请点击重试重新初始化画面。",
        "GPU frame synchronization failed.",
        "Tap Retry to reinitialize the scene.",
    ),
    WORLD_GPU_FRAME(
        "ERR-WLD-GPU-FRM", AppErrorDomain.WORLD,
        "3D 画面绘制过程中发生渲染异常。",
        "请点击重试恢复显示。",
        "A rendering error occurred while drawing the 3D frame.",
        "Tap Retry to restore the display.",
    ),
    WORLD_STUDY_FAILED(
        "ERR-WLD-STUDY", AppErrorDomain.WORLD,
        "书房室内场景准备失败。",
        "请重试加载，或先切回户外聚落视图。",
        "The study room scene could not be prepared.",
        "Tap Retry, or return to the outdoor settlement view.",
    ),
    WORLD_GLASS_FAILED(
        "ERR-WLD-GLASS", AppErrorDomain.WORLD,
        "毛玻璃画面合成暂不可用。",
        "画面将自动回退，不影响正常使用。",
        "Glass backdrop composition is temporarily unavailable.",
        "Display will fall back automatically without affecting your records.",
    ),
    WORLD_PREVIEW_FAILED(
        "ERR-WLD-PREVIEW", AppErrorDomain.WORLD,
        "蓝图 3D 预览未能完成渲染。",
        "可点击重试，若蓝图较大可稍后或切回原创材质再试。",
        "The 3D blueprint preview could not be rendered.",
        "Tap Retry, or switch to built-in textures for large blueprints.",
    ),
    WORLD_ALBUM_FAILED(
        "ERR-WLD-ALBUM", AppErrorDomain.WORLD,
        "聚落时光机画卷未能完成准备。",
        "请点击重新读取，若存档建筑较多可关闭后台应用后再试。",
        "The settlement time machine album could not be prepared.",
        "Tap Retry, or close background apps if your settlement is large.",
    ),
    WORLD_ALBUM_EXPORT(
        "ERR-WLD-EXPORT", AppErrorDomain.WORLD,
        "聚落明信片或短片导出失败。",
        "请确认目标目录可写且存储空间充足后重试。",
        "Could not export the settlement postcard or video.",
        "Ensure the folder is writable with enough free space and retry.",
    ),
    WORLD_UNKNOWN(
        "ERR-WLD-UNK", AppErrorDomain.WORLD,
        "世界加载遇到未预期的中断。",
        "你的存档数据不受影响，请点击重试。",
        "World loading stopped unexpectedly.",
        "Your saved records are safe; tap Retry.",
    ),

    // --- Blueprint Import & Library (BP) ---
    BP_FILE_TOO_LARGE(
        "ERR-BP-SIZE", AppErrorDomain.BLUEPRINT,
        "蓝图压缩文件超过 64 MiB 上限。",
        "请在 Minecraft 中缩小选区或拆分后重新导出。",
        "The blueprint file exceeds the 64 MiB compressed limit.",
        "Shrink or split the selection in Minecraft and export again.",
    ),
    BP_NBT_TOO_LARGE(
        "ERR-BP-NBT-SIZE", AppErrorDomain.BLUEPRINT,
        "蓝图解压后的数据超过 256 MiB 上限。",
        "请精简选区范围或去除冗余实体后重新导出。",
        "The uncompressed blueprint exceeds the 256 MiB limit.",
        "Reduce the selection area or extra entities and export again.",
    ),
    BP_NBT_LIMIT(
        "ERR-BP-NBT-LIM", AppErrorDomain.BLUEPRINT,
        "蓝图 NBT 结构层数、标签数或数组长度超出安全上限。",
        "请去除复杂容器/实体 NBT 数据后重新导出 .litematic。",
        "The blueprint NBT structure exceeds depth, tag, or array safety limits.",
        "Remove complex container or entity NBT data and re-export.",
    ),
    BP_NOT_GZIP(
        "ERR-BP-GZIP", AppErrorDomain.BLUEPRINT,
        "所选文件不是 gzip 压缩的 Java 版 .litematic 蓝图。",
        "请确认扩展名为 .litematic，暂不支持 .schem/.schematic 或基岩版结构。",
        "This file is not a gzip-compressed Java .litematic file.",
        "Choose a Java .litematic file (.schem, .schematic, and Bedrock files are unsupported).",
    ),
    BP_INVALID_GZIP(
        "ERR-BP-GZIP-BAD", AppErrorDomain.BLUEPRINT,
        "蓝图压缩流已损坏或传输不完整。",
        "请重新导出或重新复制该 .litematic 文件后再导入。",
        "The gzip stream in this blueprint is corrupted or truncated.",
        "Re-export or copy the .litematic file again and retry.",
    ),
    BP_INVALID_NBT(
        "ERR-BP-NBT-BAD", AppErrorDomain.BLUEPRINT,
        "蓝图内部 Java NBT 数据损坏或格式非法。",
        "请使用 Litematica 重新保存该蓝图后再试。",
        "The Java big-endian NBT data inside this file is malformed.",
        "Re-save the schematic in Litematica and import again.",
    ),
    BP_DIMENSIONS_EXCEEDED(
        "ERR-BP-DIM", AppErrorDomain.BLUEPRINT,
        "蓝图尺寸超过最大范围（水平 96 × 96，高度 256 格）。",
        "请裁剪选区尺寸或拆分为多栋建筑后再导入。",
        "Blueprint dimensions exceed the 96 × 256 × 96 block limit.",
        "Trim the selection or split it into multiple buildings.",
    ),
    BP_VOXEL_LIMIT(
        "ERR-BP-VOXEL", AppErrorDomain.BLUEPRINT,
        "蓝图非空气方块数超过 300,000 个上限。",
        "请掏空地下实心填充或缩小选区后再导入。",
        "Non-air blocks exceed the 300,000 voxel limit.",
        "Hollow out solid fill or shrink the selection and retry.",
    ),
    BP_REGION_LIMIT(
        "ERR-BP-REGION", AppErrorDomain.BLUEPRINT,
        "蓝图包含的区域（Region）数量超过 64 个上限。",
        "请在 Litematica 中合并选区后重新导出。",
        "The schematic contains more than 64 regions.",
        "Merge sub-regions in Litematica and export again.",
    ),
    BP_VOLUME_LIMIT(
        "ERR-BP-VOL", AppErrorDomain.BLUEPRINT,
        "蓝图选区总包围盒体积超过上限。",
        "请贴紧建筑外缘重新框选，去除多余空白区域。",
        "The schematic bounding volume exceeds the safety limit.",
        "Tighten the bounding box around the build to remove empty space.",
    ),
    BP_PALETTE_LIMIT(
        "ERR-BP-PALETTE", AppErrorDomain.BLUEPRINT,
        "蓝图单个区域的方块调色板超过 4,096 种状态上限。",
        "请减少方块状态种类或拆分为多个选区后重试。",
        "A region block palette exceeds the 4,096 state limit.",
        "Reduce distinct block states or split the region.",
    ),
    BP_EMPTY(
        "ERR-BP-EMPTY", AppErrorDomain.BLUEPRINT,
        "蓝图中不包含任何非空气方块。",
        "请检查选区是否框中了实际建筑并重新导出。",
        "This schematic contains no non-air blocks.",
        "Verify your selection covers the build and export again.",
    ),
    BP_LIMIT_EXCEEDED(
        "ERR-BP-LIMIT", AppErrorDomain.BLUEPRINT,
        "蓝图超出尺寸、体积或方块数量上限。",
        "请确认选区不超过 96 × 256 × 96 格且非空气方块不超过 300,000 个。",
        "The blueprint exceeds dimension, volume, or block count limits.",
        "Keep dimensions within 96 × 256 × 96 and at most 300,000 blocks.",
    ),
    BP_UNSUPPORTED_ENTITY(
        "ERR-BP-ENTITY", AppErrorDomain.BLUEPRINT,
        "蓝图含有尚不支持的动态告示牌或物品模型数据。",
        "请移除相关实体或导出简化版蓝图后重试。",
        "The blueprint contains unsupported sign or block-entity data.",
        "Remove unsupported entities or export a simplified schematic.",
    ),
    BP_OOM(
        "ERR-BP-OOM", AppErrorDomain.BLUEPRINT,
        "解析大型蓝图时设备可用内存不足。",
        "请清理后台应用后重试，或适当缩小蓝图体积。",
        "Not enough memory to parse this large blueprint.",
        "Close background apps and retry, or reduce the blueprint size.",
    ),
    BP_READ_FAILED(
        "ERR-BP-READ", AppErrorDomain.BLUEPRINT,
        "无法读取所选蓝图文件，可能权限已失效或文件被移除。",
        "请重新选择本机已下载完整的 .litematic 文件。",
        "Could not read the selected blueprint file.",
        "Choose a local, fully downloaded .litematic file again.",
    ),
    BP_INVALID_FORMAT(
        "ERR-BP-FMT", AppErrorDomain.BLUEPRINT,
        "蓝图结构不完整或字段不符合 .litematic 规范。",
        "请确认使用 Java 版 Litematica 导出后再试。",
        "The file is not a valid Java .litematic schematic.",
        "Export from Java Edition Litematica and try again.",
    ),

    // --- Storage / Backup / Preferences (STO) ---
    STORAGE_DISK_FULL(
        "ERR-STO-ENOSPC", AppErrorDomain.STORAGE,
        "设备存储空间不足，未能写入数据。",
        "请清理手机存储空间后重试，原有记录已保留。",
        "Device storage is full; data could not be written.",
        "Free up storage space and retry. Existing records are kept.",
    ),
    STORAGE_CORRUPT(
        "ERR-STO-CORRUPT", AppErrorDomain.STORAGE,
        "本地数据库校验异常，原文件已安全保留。",
        "请选择本地备份恢复，或登录云同步恢复存档。",
        "Local database verification failed; original files were preserved.",
        "Restore from a local backup or sign in to recover from the cloud.",
    ),
    STORAGE_WRITE_FAILED(
        "ERR-STO-WRITE", AppErrorDomain.STORAGE,
        "本地保存未完成，当前记录未被破坏。",
        "请稍后重试。",
        "Could not save changes locally; existing records are intact.",
        "Please try again.",
    ),
    STORAGE_OOM(
        "ERR-STO-OOM", AppErrorDomain.STORAGE,
        "设备可用内存不足，未能完成本地保存或读取。",
        "请关闭其他后台应用后重试。",
        "Not enough memory to complete the local operation.",
        "Close background apps and try again.",
    ),
    STORAGE_BUSY(
        "ERR-STO-BUSY", AppErrorDomain.STORAGE,
        "上一项写入操作仍在完成中。",
        "请等待片刻后再重试。",
        "Another storage operation is still finishing.",
        "Wait a moment and try again.",
    ),
    STORAGE_CONFLICT(
        "ERR-STO-CONFLICT", AppErrorDomain.STORAGE,
        "本地状态版本刚刚发生变化，为避免覆盖已取消本次写入。",
        "请刷新界面后重试。",
        "Local state changed concurrently; this write was cancelled to prevent overwrite.",
        "Refresh the view and try again.",
    ),
    STORAGE_PREF_SAVE_FAILED(
        "ERR-STO-PREF", AppErrorDomain.STORAGE,
        "本地偏好设置未能保存，已保留原设置。",
        "请检查存储空间后重试。",
        "Could not save local preferences; previous settings were kept.",
        "Check available storage and try again.",
    ),
    BACKUP_READ_FAILED(
        "ERR-STO-BK-READ", AppErrorDomain.STORAGE,
        "无法读取所选备份文件，可能权限不足或文件已被移动。",
        "请重新选择本机备份 JSON 文件。",
        "Could not read the selected backup file.",
        "Select a local backup JSON file again.",
    ),
    BACKUP_EXPORT_FAILED(
        "ERR-STO-BK-EXP", AppErrorDomain.STORAGE,
        "备份未能导出到目标位置。",
        "请确认所选目录可写且存储空间充足后重试。",
        "Could not export the backup to the selected location.",
        "Ensure the folder is writable with enough free space and retry.",
    ),
    BACKUP_NOT_BLOCKCOLC(
        "ERR-STO-BK-FMT", AppErrorDomain.STORAGE,
        "所选文件不是方块钟导出的备份格式。",
        "请选择方块钟生成的 JSON 备份文件。",
        "This file is not a Blockcolc backup.",
        "Choose a JSON backup exported by Blockcolc.",
    ),
    BACKUP_VERSION_UNSUPPORTED(
        "ERR-STO-BK-VER", AppErrorDomain.STORAGE,
        "当前版本暂不支持读取这份备份的格式版本。",
        "请先更新方块钟后再导入此备份。",
        "This backup format version is not supported by the current app.",
        "Update Blockcolc before importing this backup.",
    ),
    BACKUP_CHECKSUM_MISMATCH(
        "ERR-STO-BK-SHA", AppErrorDomain.STORAGE,
        "备份校验和不一致，文件可能下载不完整或被修改。",
        "请重新导出或核对原备份文件后再试。",
        "Backup checksum mismatch; the file may be incomplete or altered.",
        "Re-export or verify the original backup file and retry.",
    ),
    BACKUP_SIZE_LIMIT(
        "ERR-STO-BK-SIZE", AppErrorDomain.STORAGE,
        "备份文件或展开内容超过 100 MiB 上限。",
        "请确认选择的是正确的方块钟备份文件。",
        "The backup file or expanded payload exceeds the 100 MiB limit.",
        "Make sure you selected a valid Blockcolc backup file.",
    ),
    BACKUP_INVALID_DATA(
        "ERR-STO-BK-DATA", AppErrorDomain.STORAGE,
        "备份内容未通过数据完整性校验，当前记录未替换。",
        "请尝试选择其他时间点的备份。",
        "The backup contents failed integrity validation; current records were kept.",
        "Try another backup snapshot.",
    ),
    BACKUP_RESTORE_FAILED(
        "ERR-STO-BK-RST", AppErrorDomain.STORAGE,
        "恢复备份未完成，原记录已安全保留。",
        "请检查存储空间后重试，或选择其他回滚点。",
        "Restore did not complete; your existing records were preserved.",
        "Check free storage and retry, or pick another rollback snapshot.",
    ),
    BACKUP_LIST_UNAVAILABLE(
        "ERR-STO-BK-LIST", AppErrorDomain.STORAGE,
        "暂时无法读取本地备份列表，当前存档不受影响。",
        "请点击刷新重试。",
        "Local backup list is temporarily unavailable; current records are unaffected.",
        "Tap Refresh to try again.",
    ),

    // --- Domain / Business Rules (DOM) ---
    DOMAIN_ACTIVE_FOCUS_BLOCKS_SWITCH(
        "ERR-DOM-FOCUS-SW", AppErrorDomain.DOMAIN,
        "当前正在专注中，无法新建或切换任务。",
        "请先完成或结束本轮专注后再操作。",
        "Cannot create or switch tasks while a focus session is active.",
        "Finish or end the current focus session first.",
    ),
    DOMAIN_UNREPORTED_BLOCKS_SWITCH(
        "ERR-DOM-UNREP-SW", AppErrorDomain.DOMAIN,
        "当前任务还有未汇报的已完成专注轮次。",
        "请先提交汇报，再新建、切换或删除任务。",
        "This task has unreported completed focus rounds.",
        "Submit your progress report before switching or deleting tasks.",
    ),
    DOMAIN_ACTIVE_FOCUS_BLOCKS_DELETE(
        "ERR-DOM-FOCUS-DEL", AppErrorDomain.DOMAIN,
        "专注进行中，无法删除任务或建筑。",
        "请先结束当前专注后再试。",
        "Cannot delete a task or building while focusing.",
        "End the current focus session first.",
    ),
    DOMAIN_FOCUS_ALREADY_ACTIVE(
        "ERR-DOM-FOCUS-ACT", AppErrorDomain.DOMAIN,
        "当前已有进行中的专注轮次。",
        "请先完成或取消当前轮次后再操作。",
        "A focus session is already in progress.",
        "Complete or cancel the active session first.",
    ),
    DOMAIN_FOCUS_NOT_ACTIVE(
        "ERR-DOM-FOCUS-NONE", AppErrorDomain.DOMAIN,
        "当前没有进行中的专注轮次。",
        "页面状态已更新，请返回核对。",
        "There is no active focus session.",
        "Return to the timer to check the latest state.",
    ),
    DOMAIN_FOCUS_DEADLINE_PASSED(
        "ERR-DOM-DEADLINE", AppErrorDomain.DOMAIN,
        "本轮专注已到点结束，无需再提前结束。",
        "请刷新或直接完成本轮结算。",
        "This focus round has already reached its end time.",
        "Settle or refresh the completed round instead.",
    ),
    DOMAIN_HABIT_NEEDS_BLUEPRINT(
        "ERR-DOM-HABIT-BP", AppErrorDomain.DOMAIN,
        "该习惯任务上一栋建筑已封存，需先挑选下一栋蓝图。",
        "请先选择下一栋建筑后再继续专注。",
        "The previous habit building is complete and needs a new blueprint.",
        "Select the next building before continuing this habit.",
    ),
    DOMAIN_PROJECT_NOT_FOUND(
        "ERR-DOM-PROJ-404", AppErrorDomain.DOMAIN,
        "找不到目标任务或建筑，可能已被删除。",
        "请刷新列表确认最新状态。",
        "The target task or building no longer exists.",
        "Refresh the list to view current items.",
    ),
    DOMAIN_PROJECT_IS_MONUMENT(
        "ERR-DOM-MONUMENT", AppErrorDomain.DOMAIN,
        "该建筑已竣工封存为纪念建筑，不能再修改任务内容。",
        "如需继续同类专注，请新建任务。",
        "This building is sealed as a completed monument and cannot be edited.",
        "Create a new task to continue working.",
    ),
    DOMAIN_SUBTASK_NOT_FOUND(
        "ERR-DOM-SUB-404", AppErrorDomain.DOMAIN,
        "找不到对应的小任务，可能已被移除。",
        "请返回列表刷新查看。",
        "The selected subtask could not be found.",
        "Refresh the task list and try again.",
    ),
    DOMAIN_SUBTASK_LOCKED(
        "ERR-DOM-SUB-LOCK", AppErrorDomain.DOMAIN,
        "该任务已锁定小任务结构，无法增删小任务。",
        "你仍可重命名现有小任务或调整顺序。",
        "Subtask structure is locked for this task.",
        "You can still rename or reorder existing subtasks.",
    ),
    DOMAIN_SUBTASK_IN_USE(
        "ERR-DOM-SUB-USE", AppErrorDomain.DOMAIN,
        "该小任务正在专注中，暂时无法删除。",
        "请先结束当前专注轮次后再删除。",
        "This subtask is in use by the active focus session.",
        "End the focus session before removing it.",
    ),
    DOMAIN_SUBTASK_HAS_HISTORY(
        "ERR-DOM-SUB-HIST", AppErrorDomain.DOMAIN,
        "该小任务已有专注或汇报记录，不能删除。",
        "如需调整名称，可直接重命名该小任务。",
        "This subtask already has focus or report history and cannot be removed.",
        "Rename the subtask instead if needed.",
    ),
    DOMAIN_SUBTASK_LAST_REQUIRED(
        "ERR-DOM-SUB-LAST", AppErrorDomain.DOMAIN,
        "大型任务至少需要保留 1 个小任务。",
        "如需取消整个任务，请直接删除任务。",
        "A finite task must keep at least one subtask.",
        "Delete the task itself if you no longer need it.",
    ),
    DOMAIN_PROGRESS_DECREASE(
        "ERR-DOM-PROG-DEC", AppErrorDomain.DOMAIN,
        "汇报进度不能低于该小任务已记录的进度。",
        "请保持不低于当前进度后再提交。",
        "Reported progress cannot be lower than already saved progress.",
        "Set progress at or above the current value and submit again.",
    ),
    DOMAIN_DUPLICATE_ID(
        "ERR-DOM-DUP-ID", AppErrorDomain.DOMAIN,
        "已存在相同标识的记录，操作未重复写入。",
        "请刷新界面确认当前内容。",
        "An item with the same identifier already exists.",
        "Refresh the page to check the latest items.",
    ),
    DOMAIN_NOTE_TOO_LONG(
        "ERR-DOM-NOTE-LEN", AppErrorDomain.DOMAIN,
        "便签内容超过 200 个字符上限。",
        "请精简文字后再保存。",
        "Quick notes are limited to 200 characters.",
        "Shorten the note and save again.",
    ),
    DOMAIN_NOTE_LIMIT(
        "ERR-DOM-NOTE-MAX", AppErrorDomain.DOMAIN,
        "便签数量已达 100 条上限。",
        "请先删除部分已完成或不需要的便签。",
        "Quick notes have reached the limit of 100 items.",
        "Delete some completed or unused notes first.",
    ),
    DOMAIN_BLUEPRINT_LIBRARY_FULL(
        "ERR-DOM-BP-MAX", AppErrorDomain.DOMAIN,
        "自添加建筑蓝图库已达数量上限。",
        "请先在蓝图库中删除一份旧蓝图后再导入。",
        "Your custom building blueprint library is full.",
        "Delete an existing custom blueprint before importing a new one.",
    ),
    DOMAIN_TROPHY_LIMIT(
        "ERR-DOM-TR-MAX", AppErrorDomain.DOMAIN,
        "倒计时奖杯柜已达 200 座上限。",
        "当前阶段统计仍可查看，无法再新增奖杯记录。",
        "The countdown trophy shelf has reached its 200-trophy limit.",
        "No additional trophy records can be stored.",
    ),
    DOMAIN_INVALID_DATE(
        "ERR-DOM-DATE", AppErrorDomain.DOMAIN,
        "所选日期无效（例如该月不存在此日期或起止日期倒置）。",
        "请重新选择有效日期后再保存。",
        "The selected date or date range is invalid.",
        "Pick a valid date and save again.",
    ),
    DOMAIN_VIEW_NOT_READY(
        "ERR-DOM-STALE", AppErrorDomain.DOMAIN,
        "页面数据已落后于最新存档，操作未执行。",
        "请刷新页面后重试。",
        "This screen is out of date with the latest workspace.",
        "Refresh and try again.",
    ),
    DOMAIN_INVALID_INPUT(
        "ERR-DOM-INPUT", AppErrorDomain.DOMAIN,
        "填写内容不符合要求或超出长度限制。",
        "请检查输入项是否为空或过长后重试。",
        "Input values do not meet the required format or length.",
        "Check your input fields and try again.",
    ),

    // --- Cloud / Auth / Sync / Shared Focus / Friends / Community (CLD) ---
    CLOUD_LOGIN_FAILED(
        "ERR-CLD-AUTH", AppErrorDomain.CLOUD,
        "用户名或密码不正确。",
        "请检查拼写和大小写后重试。",
        "Username or password is incorrect.",
        "Check your credentials and try again.",
    ),
    CLOUD_UNAUTHORIZED(
        "ERR-CLD-UNAUTH", AppErrorDomain.CLOUD,
        "登录凭据已失效或在其他设备被撤销。",
        "请重新登录账户以恢复云同步。",
        "Your sign-in session expired or was revoked.",
        "Sign in again to resume cloud sync.",
    ),
    CLOUD_PASSWORD_LENGTH(
        "ERR-CLD-PWD-LEN", AppErrorDomain.CLOUD,
        "密码长度不符合要求。",
        "请输入 10–256 个字符的密码。",
        "Password length is out of range.",
        "Use a password of 10–256 characters.",
    ),
    CLOUD_CURRENT_PASSWORD_INVALID(
        "ERR-CLD-PWD-OLD", AppErrorDomain.CLOUD,
        "当前密码不正确。",
        "请核对原密码后重新输入。",
        "The current password is incorrect.",
        "Check your current password and try again.",
    ),
    CLOUD_PASSWORD_UNCHANGED(
        "ERR-CLD-PWD-SAME", AppErrorDomain.CLOUD,
        "新密码不能与当前密码相同。",
        "请设置一个不同的新密码。",
        "The new password matches your current password.",
        "Choose a different password.",
    ),
    CLOUD_PASSWORD_MISMATCH(
        "ERR-CLD-PWD-DIFF", AppErrorDomain.CLOUD,
        "两次输入的新密码不一致。",
        "请确认两栏输入完全一致。",
        "The new passwords do not match.",
        "Re-enter both password fields identically.",
    ),
    CLOUD_USERNAME_FORMAT(
        "ERR-CLD-USR-FMT", AppErrorDomain.CLOUD,
        "用户名格式不符合要求。",
        "请使用 3–32 位字母、数字或下划线。",
        "Invalid username format.",
        "Use 3–32 letters, numbers, or underscores.",
    ),
    CLOUD_USERNAME_TAKEN(
        "ERR-CLD-USR-USED", AppErrorDomain.CLOUD,
        "这个用户名已被其他账户占用。",
        "请更换一个用户名重试。",
        "This username is already taken.",
        "Choose another username.",
    ),
    CLOUD_LOCAL_CREDENTIALS_UNAVAILABLE(
        "ERR-CLD-CRED", AppErrorDomain.CLOUD,
        "本机安全凭据存储暂不可读（系统密钥可能已重置）。",
        "请退出本机账户后重新登录，本地存档不受影响。",
        "Local secure credentials could not be read.",
        "Sign out on this device and sign in again; local records remain safe.",
    ),
    CLOUD_RATE_LIMIT(
        "ERR-CLD-RATE", AppErrorDomain.CLOUD,
        "请求过于频繁，已触发云端限流保护。",
        "请稍等几分钟后再试。",
        "Too many requests; cloud rate limit reached.",
        "Wait a few minutes and try again.",
    ),
    CLOUD_AUTH_BUSY(
        "ERR-CLD-AUTH-BUSY", AppErrorDomain.CLOUD,
        "云端登录验证队列繁忙。",
        "请稍候几秒后重试。",
        "Authentication service is busy.",
        "Wait a few seconds and try again.",
    ),
    CLOUD_DEVICE_LIMIT(
        "ERR-CLD-DEVLIMIT", AppErrorDomain.CLOUD,
        "该账户已达到同时登录设备数量上限。",
        "请在其他已登录设备的「设备管理」中移除旧设备后再登录。",
        "This account has reached the maximum number of signed-in devices.",
        "Revoke an unused device from another signed-in client first.",
    ),
    CLOUD_STORAGE_QUOTA(
        "ERR-CLD-QUOTA", AppErrorDomain.CLOUD,
        "该账户的云端蓝图资产配额已满。",
        "请清理不再使用的自添加大型蓝图后重新同步。",
        "Your cloud asset storage quota is full.",
        "Remove unused large custom blueprints and sync again.",
    ),
    CLOUD_ASSET_TOO_LARGE(
        "ERR-CLD-ASSET-SZ", AppErrorDomain.CLOUD,
        "单份蓝图资产体积超出云端上传上限。",
        "请缩小该蓝图体积，或将其仅保留在本机。",
        "A blueprint asset exceeds the single-file cloud upload limit.",
        "Reduce the blueprint size or keep it local.",
    ),
    CLOUD_WORKSPACE_TOO_LARGE(
        "ERR-CLD-WS-SZ", AppErrorDomain.CLOUD,
        "当前存档数据量超出了云端单次同步容量上限。",
        "可先导出本地 JSON 备份，并清理冗余大型自定义蓝图后重试。",
        "Your workspace exceeds the cloud sync size limit.",
        "Export a local JSON backup and trim unused large custom blueprints before retrying.",
    ),
    CLOUD_ENTITY_TOO_LARGE(
        "ERR-CLD-ENT-SZ", AppErrorDomain.CLOUD,
        "单条同步记录超出云端长度上限。",
        "请检查近期导入内容后重试同步。",
        "A single workspace entry exceeds the cloud size limit.",
        "Check recent edits or imports and sync again.",
    ),
    CLOUD_SERVER_BUSY(
        "ERR-CLD-BUSY", AppErrorDomain.CLOUD,
        "云端当前大文件传输繁忙。",
        "本机数据已保留，请等待片刻后自动或手动重试。",
        "The cloud server is busy with large transfers.",
        "Your local data is kept; try again in a moment.",
    ),
    CLOUD_INTERNAL_ERROR(
        "ERR-CLD-SERVER", AppErrorDomain.CLOUD,
        "云端服务处理请求时发生内部错误。",
        "本地专注与记录不受影响，请稍后再试。",
        "The cloud server encountered an internal error.",
        "Local focus and records remain usable; try again later.",
    ),
    CLOUD_SYNC_CONFLICT(
        "ERR-CLD-CONFLICT", AppErrorDomain.CLOUD,
        "两台设备修改了同一条记录。",
        "本机内容已保留，请选择要使用的工作区。",
        "Both devices changed the same record.",
        "Your local data is kept; choose which workspace to use.",
    ),
    CLOUD_DOMAIN_CONFLICT(
        "ERR-CLD-DOMAIN", AppErrorDomain.CLOUD,
        "云端工作区校验未通过。",
        "本机内容已保留，请刷新同步或稍后重试。",
        "Cloud workspace validation did not pass.",
        "Your local data is retained; try syncing again.",
    ),
    CLOUD_SANDBOX_CONFLICT(
        "ERR-CLD-SANDBOX", AppErrorDomain.CLOUD,
        "本机与云端的聚落沙盒布局存在冲突。",
        "本机沙盒改动已保留，修改布局前请先导出本地备份。",
        "The cloud settlement layout differs from your local sandbox edits.",
        "Export a local backup before applying changes.",
    ),
    CLOUD_SANDBOX_MODE_CHANGED(
        "ERR-CLD-SBX-MODE", AppErrorDomain.CLOUD,
        "云同步沙盒格式刚刚更新。",
        "请重新同步以核对工作区状态。",
        "Cloud sandbox sync format just changed.",
        "Sync again to verify the workspace.",
    ),
    CLOUD_SANDBOX_NEWER(
        "ERR-CLD-SBX-NEW", AppErrorDomain.CLOUD,
        "云端包含新版沙盒布局数据。",
        "请更新方块钟后再应用这份工作区。",
        "The cloud contains newer sandbox data.",
        "Update Blockcolc before applying this workspace.",
    ),
    CLOUD_WORKSPACE_REPLACED(
        "ERR-CLD-REPLACED", AppErrorDomain.CLOUD,
        "云端历史记录已被另一台设备替换。",
        "请先选择本机的同步处理方式。",
        "Cloud history was replaced by another device.",
        "Choose how this device should sync.",
    ),
    CLOUD_WORKSPACE_UPGRADE_REQUIRED(
        "ERR-CLD-WS-UPG", AppErrorDomain.CLOUD,
        "云端存档需先完成版本升级后才能执行此操作。",
        "请先手动同步一次工作区后再重试。",
        "The cloud workspace needs to finish upgrading first.",
        "Run a normal sync once and try again.",
    ),
    CLOUD_CLIENT_UPDATE_REQUIRED(
        "ERR-CLD-CLI-UPG", AppErrorDomain.CLOUD,
        "云端已启用新版本功能，当前客户端版本过旧。",
        "请更新方块钟后继续云同步。",
        "The cloud workspace uses newer features not supported by this app version.",
        "Update Blockcolc to continue syncing.",
    ),
    CLOUD_EXECUTION_ELSEWHERE(
        "ERR-CLD-EXEC", AppErrorDomain.CLOUD,
        "当前专注计划由另一台设备控制。",
        "请刷新状态，或在账户页主动接管执行权。",
        "Another device controls this focus plan.",
        "Refresh status or take over execution in Account settings.",
    ),
    CLOUD_VIEW_ONLY(
        "ERR-CLD-VIEWONLY", AppErrorDomain.CLOUD,
        "本机当前处于「仅查看」模式，不能直接修改专注计划。",
        "请在「账户与云同步」中将本机设为执行设备。",
        "This device is currently in view-only mode.",
        "Take over execution in Account & cloud settings.",
    ),
    CLOUD_BACKUP_NOT_SYNCED(
        "ERR-CLD-BK-PEND", AppErrorDomain.CLOUD,
        "本机尚有改动未同步到云端，暂不能生成云端备份。",
        "请等待同步完成后再立即备份。",
        "Local changes are still syncing to the cloud.",
        "Try capturing a cloud backup once sync finishes.",
    ),
    CLOUD_NO_BACKUP(
        "ERR-CLD-BK-NONE", AppErrorDomain.CLOUD,
        "云端尚未生成任何可恢复的备份快照。",
        "可先点击「立即备份」保存当前存档。",
        "No cloud backup snapshot exists yet.",
        "Capture a backup first before restoring.",
    ),
    CLOUD_BACKUP_CORRUPT(
        "ERR-CLD-BK-BAD", AppErrorDomain.CLOUD,
        "云端备份快照校验异常，已停止恢复。",
        "本机记录未被替换，请稍后重试或使用本地备份。",
        "The cloud backup snapshot failed integrity checks.",
        "Local records are untouched; retry later or use a local backup.",
    ),
    CLOUD_ASSET_CORRUPT(
        "ERR-CLD-AST-BAD", AppErrorDomain.CLOUD,
        "云端蓝图资产文件校验损坏。",
        "请重试同步，系统会尝试用本机完好原件修复。",
        "A cloud blueprint asset failed integrity verification.",
        "Retry syncing so intact local copies can repair it.",
    ),
    CLOUD_MISSING_ASSET(
        "ERR-CLD-AST-404", AppErrorDomain.CLOUD,
        "云端缺少部分蓝图资产文件。",
        "请重新同步以补传缺失的蓝图文件。",
        "One or more blueprint assets are missing on the server.",
        "Sync again to upload missing assets.",
    ),
    CLOUD_EXTERNAL_FOCUS(
        "ERR-CLD-EXT-ACT", AppErrorDomain.CLOUD,
        "这个账号正在其他已接入软件中专注。",
        "请等待第三方专注结束后再在本机开始。",
        "This account is currently focusing in an integrated app.",
        "Finish the external focus session first.",
    ),
    CLOUD_EXTERNAL_OVERLAP(
        "ERR-CLD-EXT-OVL", AppErrorDomain.CLOUD,
        "有本机离线记录与已同步的第三方专注重叠。",
        "请在冲突列表中选择保留哪一方记录。",
        "An offline record overlaps an accepted external focus session.",
        "Resolve the overlap in the conflict sheet.",
    ),
    CLOUD_SHARED_FOCUS_REQUIRED(
        "ERR-CLD-SF-REQ", AppErrorDomain.CLOUD,
        "该账户已开启多设备共用专注，需要新版客户端支持。",
        "请更新方块钟后继续同步多设备专注。",
        "Shared multi-device focus requires a newer app version.",
        "Update Blockcolc to continue syncing shared focus.",
    ),
    CLOUD_SHARED_FOCUS_DISABLED(
        "ERR-CLD-SF-OFF", AppErrorDomain.CLOUD,
        "该账户未开启多设备共用专注。",
        "如需跨端直接操控，请在账户页开启该功能。",
        "Shared focus is not enabled on this account.",
        "Enable it in Account & cloud settings if needed.",
    ),
    CLOUD_PLAN_IN_PROGRESS(
        "ERR-CLD-PLAN-ACT", AppErrorDomain.CLOUD,
        "当前已有进行中的专注计划。",
        "请先同步、完成或取消当前计划后再调整此项设置。",
        "A focus plan is currently in progress.",
        "Finish or cancel the active plan before changing this setting.",
    ),
    CLOUD_PLAN_CHANGED(
        "ERR-CLD-PLAN-CHG", AppErrorDomain.CLOUD,
        "专注状态或轮次已在另一台设备上更新。",
        "正在同步最新进度，请确认后再操作。",
        "Focus status or rounds changed on another device.",
        "Wait for the latest state to refresh before retrying.",
    ),
    CLOUD_ORIGIN_ONLY(
        "ERR-CLD-ORIGIN", AppErrorDomain.CLOUD,
        "该项专注状态仅由发起专注的设备负责同步。",
        "请在发起专注的设备上查看或继续。",
        "Only the device that started this focus reports this update.",
        "Check or continue on the originating device.",
    ),
    CLOUD_OFFLINE_ENDED(
        "ERR-CLD-OFF-END", AppErrorDomain.CLOUD,
        "离线专注轮次已经结束。",
        "正在将记录合并到云端历史。",
        "The offline round has already ended.",
        "Its history is being reconciled with the cloud.",
    ),
    CLOUD_FOCUS_OVERLAP(
        "ERR-CLD-FOC-OVL", AppErrorDomain.CLOUD,
        "提交的离线专注时间与已有记录重叠。",
        "请前往离线冲突列表选择保留方案。",
        "Submitted offline focus overlaps an existing record.",
        "Choose which session to keep in the conflict sheet.",
    ),
    CLOUD_CANCEL_REASON_REQUIRED(
        "ERR-CLD-CAN-RSN", AppErrorDomain.CLOUD,
        "结束或中断本次专注需要选择原因。",
        "请选择一个中断原因后再提交。",
        "A cancellation reason is required.",
        "Select a reason before submitting.",
    ),
    CLOUD_FRIEND_NOT_FOUND(
        "ERR-CLD-FRD-404", AppErrorDomain.CLOUD,
        "没有找到该好友，或对方未开启好友功能。",
        "请核对好友邀请码后重试。",
        "Friend not found or friends are disabled on their account.",
        "Verify the invite code and try again.",
    ),
    CLOUD_FRIENDS_DISABLED(
        "ERR-CLD-FRD-OFF", AppErrorDomain.CLOUD,
        "当前账户或对方尚未开启好友功能。",
        "请先开启好友功能后再操作。",
        "Friends feature is currently disabled.",
        "Enable friends first before retrying.",
    ),
    CLOUD_INVITE_EXISTS(
        "ERR-CLD-INV-DUP", AppErrorDomain.CLOUD,
        "已经向该用户发送过好友邀请，或你们已是好友。",
        "请刷新好友列表查看最新状态。",
        "An invite already exists or you are already friends.",
        "Refresh the friends list to check current status.",
    ),
    CLOUD_READ_ONLY_FRIEND(
        "ERR-CLD-FRD-RO", AppErrorDomain.CLOUD,
        "该好友为只读公开来源，不支持此项互动操作。",
        "如需取消关注，可直接移除该好友。",
        "This is a read-only friend source and does not support this action.",
        "Remove the friend if you no longer wish to follow them.",
    ),
    CLOUD_TOO_MANY_INTEGRATIONS(
        "ERR-CLD-INT-MAX", AppErrorDomain.CLOUD,
        "已达到第三方接入令牌数量上限。",
        "请先撤销不再使用的旧令牌后再生成新令牌。",
        "You have reached the maximum number of integration tokens.",
        "Revoke an unused token before creating a new one.",
    ),
    CLOUD_SUBMISSION_PERMISSION(
        "ERR-CLD-SUB-PERM", AppErrorDomain.CLOUD,
        "尚未确认作品开源授权协议。",
        "请勾选 Apache-2.0 授权确认后再提交。",
        "Artwork license confirmation is required.",
        "Confirm Apache-2.0 authorization before submitting.",
    ),
    CLOUD_SUBMISSION_QUOTA(
        "ERR-CLD-SUB-QTA", AppErrorDomain.CLOUD,
        "当前投稿数量已达配额（最多同时待审 4 份，每日 8 次）。",
        "请等待审核结果或明日再提交。",
        "Submission quota reached (max 4 pending, 8 per day).",
        "Wait for review or try again tomorrow.",
    ),
    CLOUD_SUBMISSION_FULL(
        "ERR-CLD-SUB-FULL", AppErrorDomain.CLOUD,
        "社区投稿审核队列当前已满。",
        "请稍后再试。",
        "The community submission queue is currently full.",
        "Please try again later.",
    ),
    CLOUD_SUBMISSION_TOO_LARGE(
        "ERR-CLD-SUB-SIZE", AppErrorDomain.CLOUD,
        "投稿图纸超过 60,000 方块或 8 MiB 上限。",
        "请精简建筑体积后重新导入再提交。",
        "The submitted blueprint exceeds 60,000 blocks or 8 MiB.",
        "Use a smaller blueprint and try again.",
    ),
    CLOUD_SUBMISSION_INVALID(
        "ERR-CLD-SUB-BAD", AppErrorDomain.CLOUD,
        "投稿图纸校验未通过，或名称超过 80 个字符。",
        "请检查蓝图名称与署名后重新提交。",
        "Invalid submission blueprint or title exceeds 80 characters.",
        "Check the title and credit fields and retry.",
    ),
    CLOUD_SUBMISSION_NOT_PENDING(
        "ERR-CLD-SUB-ST", AppErrorDomain.CLOUD,
        "该投稿状态已更新（已审核或已撤回）。",
        "请刷新投稿列表查看最新进度。",
        "This submission is no longer pending.",
        "Refresh the list to check its latest status.",
    ),
    CLOUD_LOCAL_CHANGED(
        "ERR-CLD-LOCAL-CHG", AppErrorDomain.CLOUD,
        "同步期间本机产生了新的修改，已优先保留本机改动。",
        "稍后将自动重新同步。",
        "Local changes occurred during sync and were preserved.",
        "Sync will retry automatically.",
    ),
    CLOUD_EMPTY(
        "ERR-CLD-EMPTY", AppErrorDomain.CLOUD,
        "云端暂无可恢复的存档记录，本机内容已保留。",
        "可选择以本机内容上传同步。",
        "The cloud workspace is empty; local records were kept.",
        "Choose to sync from this device.",
    ),
    CLOUD_DEVICE_OOM(
        "ERR-CLD-OOM", AppErrorDomain.CLOUD,
        "同步大型存档时设备可用内存不足。",
        "请关闭后台应用后重新同步。",
        "This device ran out of memory while syncing a large workspace.",
        "Close background apps and retry sync.",
    ),
    CLOUD_DIGEST_MISMATCH(
        "ERR-CLD-VERIFY", AppErrorDomain.CLOUD,
        "云端传输的数据未通过完整性校验。",
        "请检查网络稳定性后重新同步。",
        "Downloaded cloud data failed integrity verification.",
        "Check your network connection and sync again.",
    ),
    CLOUD_TIMEOUT(
        "ERR-CLD-TIMEOUT", AppErrorDomain.CLOUD,
        "同步暂不可用：云端请求超时。",
        "请重新同步以核对最新结果。",
        "Sync unavailable: the cloud request timed out.",
        "Sync again to verify the latest state.",
    ),
    CLOUD_TLS_FAILED(
        "ERR-CLD-TLS", AppErrorDomain.CLOUD,
        "无法建立安全加密连接（TLS 证书校验失败）。",
        "请检查设备系统日期、时间及代理设置后重试。",
        "Could not verify the secure TLS connection.",
        "Check your device date, time, and proxy settings, then retry.",
    ),
    CLOUD_OFFLINE(
        "ERR-CLD-OFFLINE", AppErrorDomain.CLOUD,
        "同步暂不可用：当前无法连接到云端服务器。",
        "本地专注与记录照常可用，联网后请重试。",
        "Sync unavailable: cannot reach the cloud server.",
        "Local focus and records remain usable; retry once online.",
    ),
    CLOUD_UNKNOWN(
        "ERR-CLD-UNK", AppErrorDomain.CLOUD,
        "同步暂不可用：云端请求未完成。",
        "本地专注和记录仍可使用，请稍后重试。",
        "Sync is unavailable right now.",
        "Local focus and data remain usable; try again later.",
    ),

    // --- Resource Packs (RES) ---
    RESOURCE_SIZE_LIMIT(
        "ERR-RES-SIZE", AppErrorDomain.RESOURCE,
        "资源包超过导入大小上限（ZIP 32 MiB，客户端 JAR 64 MiB）。",
        "请精简非方块资源或选择更小的材质包。",
        "Resource pack exceeds size limits (32 MiB ZIP, 64 MiB JAR).",
        "Trim unused assets or pick a smaller pack.",
    ),
    RESOURCE_NO_USABLE_ASSETS(
        "ERR-RES-EMPTY", AppErrorDomain.RESOURCE,
        "压缩包内未找到可用的 Java 版方块材质或模型。",
        "请确认包内包含 assets/minecraft/textures/block 与 models/block。",
        "No usable Java block textures or models were found in this archive.",
        "Ensure it contains assets/minecraft/textures/block and models/block.",
    ),
    RESOURCE_MISSING_MCMETA(
        "ERR-RES-MCMETA", AppErrorDomain.RESOURCE,
        "资源包根目录缺少 pack.mcmeta 描述文件。",
        "请确认直接压缩的是资源包内容目录，而非外层文件夹。",
        "pack.mcmeta is missing at the root of the resource pack.",
        "Zip the pack contents directly rather than an outer wrapper folder.",
    ),
    RESOURCE_INVALID_MCMETA(
        "ERR-RES-META-BAD", AppErrorDomain.RESOURCE,
        "资源包的 pack.mcmeta 格式无效或 JSON 语法错误。",
        "请修正 pack.mcmeta 后重新打包导入。",
        "pack.mcmeta is invalid or contains malformed JSON.",
        "Fix pack.mcmeta and re-import the pack.",
    ),
    RESOURCE_INVALID_ZIP(
        "ERR-RES-ZIP", AppErrorDomain.RESOURCE,
        "资源包 ZIP/JAR 文件损坏或格式非法。",
        "请重新下载完整的资源包压缩文件后导入。",
        "The resource pack archive is corrupted or not a valid ZIP/JAR.",
        "Re-download the archive and import again.",
    ),
    RESOURCE_ENCRYPTED_ZIP(
        "ERR-RES-ENC", AppErrorDomain.RESOURCE,
        "不支持加密或带密码保护的资源包压缩文件。",
        "请解压后以无密码标准 ZIP 重新打包。",
        "Encrypted or password-protected ZIP archives are not supported.",
        "Repack as a standard unencrypted ZIP and retry.",
    ),
    RESOURCE_ZIP64_UNSUPPORTED(
        "ERR-RES-ZIP64", AppErrorDomain.RESOURCE,
        "暂不支持 ZIP64 扩展格式的资源包。",
        "请使用标准 ZIP 格式重新压缩后导入。",
        "ZIP64 resource archives are not supported.",
        "Recompress as a standard ZIP archive and import again.",
    ),
    RESOURCE_COMPRESSION_UNSUPPORTED(
        "ERR-RES-COMP", AppErrorDomain.RESOURCE,
        "资源包使用了不支持的压缩算法（仅支持 Store/Deflate）。",
        "请使用标准 ZIP（Deflate）重新打包后导入。",
        "Archive uses an unsupported compression method (Store/Deflate only).",
        "Repack using standard ZIP Deflate compression.",
    ),
    RESOURCE_UNSAFE_PATH(
        "ERR-RES-PATH", AppErrorDomain.RESOURCE,
        "资源包内包含非法或不安全的相对文件路径。",
        "请检查并移除异常路径条目后重新打包。",
        "The archive contains unsafe or invalid entry paths.",
        "Remove invalid paths and repack the archive.",
    ),
    RESOURCE_DUPLICATE_PATH(
        "ERR-RES-DUP", AppErrorDomain.RESOURCE,
        "资源包内存在重复的文件路径条目。",
        "请清理重复文件后重新压缩导入。",
        "The archive contains duplicate file paths.",
        "Remove duplicate entries and repack.",
    ),
    RESOURCE_CASE_COLLISION(
        "ERR-RES-CASE", AppErrorDomain.RESOURCE,
        "资源包内存在仅大小写不同的冲突文件名。",
        "请统一使用小写文件名后重新打包。",
        "The archive contains paths that collide differing only by letter case.",
        "Normalize filenames to lowercase and repack.",
    ),
    RESOURCE_TOO_MANY_FILES(
        "ERR-RES-FILES", AppErrorDomain.RESOURCE,
        "资源包内文件总数超出安全上限。",
        "请移除音频、实体等非方块文件后重试。",
        "The archive contains too many file entries.",
        "Remove unused audio or non-block files and retry.",
    ),
    RESOURCE_FILE_TOO_LARGE(
        "ERR-RES-FILE-SZ", AppErrorDomain.RESOURCE,
        "资源包内单个贴图或配置文件超出大小上限。",
        "请降低超高分辨率贴图尺寸后再导入。",
        "A single entry inside the pack exceeds the file size limit.",
        "Downscale oversized textures and try again.",
    ),
    RESOURCE_UNCOMPRESSED_TOO_LARGE(
        "ERR-RES-UNCOMP", AppErrorDomain.RESOURCE,
        "资源包解压后的总大小超过安全上限。",
        "请精简非方块资源或选择较低分辨率的材质包。",
        "Total uncompressed pack size exceeds the safety limit.",
        "Trim non-block assets or choose a lower-resolution pack.",
    ),
    RESOURCE_LIBRARY_FULL(
        "ERR-RES-LIB-FULL", AppErrorDomain.RESOURCE,
        "本机材质包库已满。",
        "请先删除不再使用的旧材质包后再导入。",
        "Your local resource pack library is full.",
        "Delete an existing pack before importing another.",
    ),
    RESOURCE_CONTENT_MISSING(
        "ERR-RES-MISSING", AppErrorDomain.RESOURCE,
        "已保存的资源包原件缺失或已变化。",
        "请重新导入该材质包，或先切回方块钟原创材质。",
        "The stored resource pack file is missing or changed.",
        "Re-import the pack or switch to built-in textures.",
    ),
    RESOURCE_STORAGE_UNAVAILABLE(
        "ERR-RES-STORAGE", AppErrorDomain.RESOURCE,
        "无法写入本机材质包目录（存储空间可能不足）。",
        "请清理存储空间后重试，原有材质包已保留。",
        "Could not write to local resource pack storage.",
        "Check free storage space and retry.",
    ),
    RESOURCE_ATLAS_TOO_LARGE(
        "ERR-RES-ATLAS", AppErrorDomain.RESOURCE,
        "材质贴图总尺寸超出图集上限（可能分辨率过高，如 128x/256x）。",
        "建议使用 16x/32x 材质包，或先切回方块钟原创材质。",
        "Textures exceed the GPU atlas limit (pack resolution may be too high).",
        "Use a 16x/32x pack or switch to built-in textures.",
    ),
    RESOURCE_TOO_MANY_TEXTURES(
        "ERR-RES-TEX-MAX", AppErrorDomain.RESOURCE,
        "材质包激活的方块贴图或动画帧过多，超出图集容量。",
        "请减少叠加包数量或切回方块钟原创材质。",
        "Too many block textures or animation frames for the texture atlas.",
        "Reduce active packs or switch to built-in textures.",
    ),
    RESOURCE_INVALID_TEXTURE(
        "ERR-RES-PNG", AppErrorDomain.RESOURCE,
        "资源包内包含无法解码的 PNG 贴图或无效动画帧配置。",
        "请检查材质包纹理完整性，或换用其他资源包。",
        "The pack contains an invalid PNG texture or animation strip.",
        "Verify the pack textures or choose another pack.",
    ),
    RESOURCE_OOM(
        "ERR-RES-OOM", AppErrorDomain.RESOURCE,
        "加载或合并材质包时设备内存不足。",
        "请清理后台应用后重试，或切回方块钟原创材质。",
        "Not enough memory to load or pack this resource pack.",
        "Close background apps or switch to built-in textures.",
    ),
    RESOURCE_WORLD_FAILED(
        "ERR-RES-WORLD", AppErrorDomain.RESOURCE,
        "当前材质包在 3D 世界中准备失败。",
        "可点击重试，或切回方块钟原创材质立即恢复显示。",
        "Active resource pack failed to prepare for the 3D world.",
        "Tap Retry, or switch back to built-in textures.",
    ),
    RESOURCE_OPERATION_FAILED(
        "ERR-RES-OP", AppErrorDomain.RESOURCE,
        "无法读取或保存本机资源包，原件已保留。",
        "请点击刷新或重试。",
        "Could not read or save the local resource pack; originals were kept.",
        "Tap Refresh or Retry.",
    ),

    // --- Audio (AUD) ---
    AUDIO_LIBRARY_FULL(
        "ERR-AUD-FULL", AppErrorDomain.AUDIO,
        "自定义白噪音已达 8 份上限。",
        "请先删除一份已有录音后再导入。",
        "Custom ambience library is full (max 8 tracks).",
        "Remove an existing track before importing.",
    ),
    AUDIO_TOO_LARGE(
        "ERR-AUD-SIZE", AppErrorDomain.AUDIO,
        "所选音频文件超过 64 MiB 上限。",
        "请压缩音质或裁剪时长后再导入。",
        "The audio file exceeds the 64 MiB limit.",
        "Compress or trim the audio file and retry.",
    ),
    AUDIO_INVALID_MEDIA(
        "ERR-AUD-MEDIA", AppErrorDomain.AUDIO,
        "文件不是有效音频，或时长超过 3 小时上限。",
        "请选择 3 小时以内的常见音频格式（MP3/OGG/M4A/WAV）。",
        "Not a valid audio file, or duration exceeds 3 hours.",
        "Choose a standard audio file under 3 hours.",
    ),
    AUDIO_CONTENT_MISSING(
        "ERR-AUD-MISSING", AppErrorDomain.AUDIO,
        "本机音频原件缺失或已被修改。",
        "请重新导入该音频，或切换为内置白噪音。",
        "The saved audio file is missing or modified.",
        "Re-import the file or switch to built-in ambience.",
    ),
    AUDIO_STORAGE_UNAVAILABLE(
        "ERR-AUD-STORAGE", AppErrorDomain.AUDIO,
        "无法写入本机音频目录（存储空间可能不足）。",
        "请清理存储空间后重试。",
        "Could not write to local audio storage.",
        "Check free storage space and try again.",
    ),
    AUDIO_START_FAILED(
        "ERR-AUD-START", AppErrorDomain.AUDIO,
        "系统限制导致后台音频服务未能启动。",
        "请保持应用在前台点击重试，或检查系统后台限制。",
        "System restrictions prevented starting the audio service.",
        "Keep the app in the foreground and tap Retry.",
    ),
    AUDIO_FOCUS_DENIED(
        "ERR-AUD-FOCUS", AppErrorDomain.AUDIO,
        "未能获取系统音频焦点（可能正在通话或被其他应用独占）。",
        "请结束其他音频占用后点击重试。",
        "Could not obtain audio focus (another app or call holds it).",
        "Stop competing audio playback and tap Retry.",
    ),
    AUDIO_DECODE_FAILED(
        "ERR-AUD-DECODE", AppErrorDomain.AUDIO,
        "设备解码器无法播放该音频编码格式。",
        "请转换为常见 MP3/M4A/WAV 后重新导入，或切回内置音效。",
        "The device could not decode this audio format.",
        "Convert to MP3/M4A/WAV and re-import, or use built-in ambience.",
    ),
    AUDIO_LIBRARY_FAILED(
        "ERR-AUD-LIB", AppErrorDomain.AUDIO,
        "无法读取或保存本机音频，原文件已保留。",
        "请点击重试。",
        "Could not read or save local audio; existing files were kept.",
        "Tap Retry.",
    ),
    AUDIO_PLAYBACK_FAILED(
        "ERR-AUD-PLAY", AppErrorDomain.AUDIO,
        "白噪音暂未正常播放。",
        "请点击重试，或切换为内置自然白噪音。",
        "Ambience playback could not start.",
        "Tap Retry, or switch to built-in ambience.",
    ),

    // --- Weather (WTH) ---
    WEATHER_LOCATION_PERMISSION(
        "ERR-WTH-PERM", AppErrorDomain.WEATHER,
        "缺少定位权限，当前使用本地模拟天气。",
        "请在系统权限中允许定位后重试。",
        "Location permission is denied; using local weather.",
        "Grant location permission and retry.",
    ),
    WEATHER_LOCATION_OFF(
        "ERR-WTH-GPS", AppErrorDomain.WEATHER,
        "系统定位服务未开启，当前使用本地天气。",
        "请开启手机定位开关后重试。",
        "System location services are off; using local weather.",
        "Enable location services and retry.",
    ),
    WEATHER_LOCATION_UNAVAILABLE(
        "ERR-WTH-LOC", AppErrorDomain.WEATHER,
        "暂时无法获取当前位置。",
        "请稍后重试或移至信号较好的位置。",
        "Current location is temporarily unavailable.",
        "Try again shortly.",
    ),
    WEATHER_CONSENT_REQUIRED(
        "ERR-WTH-CONSENT", AppErrorDomain.WEATHER,
        "尚未允许向和风天气发送粗略网格位置，当前使用本地天气。",
        "如需同步现实天气，请点击下方允许按钮。",
        "Location sharing with QWeather is not permitted yet; using local weather.",
        "Allow coarse location sharing below to sync live weather.",
    ),
    WEATHER_LOGIN_REQUIRED(
        "ERR-WTH-AUTH", AppErrorDomain.WEATHER,
        "同步现实天气需要登录方块钟云账户，当前使用本地天气。",
        "请先在「账户与云同步」中登录。",
        "Sign in to Blockcolc Cloud to sync live weather; using local weather.",
        "Sign in under Account & cloud settings.",
    ),
    WEATHER_TOKEN_UNAVAILABLE(
        "ERR-WTH-TOKEN", AppErrorDomain.WEATHER,
        "云端短期天气令牌服务未启用，当前使用本地天气。",
        "不影响本机使用，可稍后再试。",
        "Weather token service is not enabled; using local weather.",
        "Try again later.",
    ),
    WEATHER_PROVIDER_UNAVAILABLE(
        "ERR-WTH-SVC", AppErrorDomain.WEATHER,
        "天气服务暂不可用，当前使用本地天气。",
        "请稍后点击重新同步。",
        "Weather service is temporarily unavailable; using local weather.",
        "Tap Resync later.",
    ),
    WEATHER_NOT_CONFIGURED(
        "ERR-WTH-CFG", AppErrorDomain.WEATHER,
        "当前安装包未配置天气服务接口。",
        "应用将自动使用本地天气。",
        "This build is not configured for live weather.",
        "Local weather will be used automatically.",
    ),
    WEATHER_SIGNING_UNAVAILABLE(
        "ERR-WTH-SIGN", AppErrorDomain.WEATHER,
        "无法读取应用签名信息，未能请求天气接口。",
        "请确认安装包完整后重试。",
        "Could not read the app signing identity.",
        "Verify the app installation and retry.",
    ),
    WEATHER_ACCESS_DENIED(
        "ERR-WTH-DENY", AppErrorDomain.WEATHER,
        "天气接口因应用或安全策略拒绝了本次请求。",
        "请更新应用或稍后再试。",
        "The weather API rejected this request due to access restrictions.",
        "Update the app or try again later.",
    ),
    WEATHER_QUOTA_LIMITED(
        "ERR-WTH-QUOTA", AppErrorDomain.WEATHER,
        "天气服务额度受限或请求过频，当前使用本地天气。",
        "请稍后再试。",
        "Weather API quota or rate limit reached; using local weather.",
        "Try again later.",
    ),
    WEATHER_API_CONFIG(
        "ERR-WTH-API", AppErrorDomain.WEATHER,
        "天气接口地址或版本已不可用。",
        "请检查方块钟是否有新版本更新。",
        "The weather API endpoint is unavailable or deprecated.",
        "Check for a Blockcolc update.",
    ),
    WEATHER_OFFLINE(
        "ERR-WTH-OFFLINE", AppErrorDomain.WEATHER,
        "网络不可用，无法同步现实天气。",
        "联网后点击重新同步。",
        "Network unavailable for live weather.",
        "Tap Resync once connected.",
    ),
    WEATHER_TIMEOUT(
        "ERR-WTH-TIMEOUT", AppErrorDomain.WEATHER,
        "天气数据请求超时。",
        "请稍后点击重新同步。",
        "Weather request timed out.",
        "Tap Resync to try again.",
    ),
    WEATHER_TLS_FAILED(
        "ERR-WTH-TLS", AppErrorDomain.WEATHER,
        "天气服务安全连接校验失败（TLS 异常）。",
        "请检查系统日期时间及代理设置后重试。",
        "Secure TLS verification failed for weather service.",
        "Check device date, time, and proxy settings, then retry.",
    ),
    WEATHER_DATA_INVALID(
        "ERR-WTH-DATA", AppErrorDomain.WEATHER,
        "天气服务返回了无法解析的数据。",
        "当前使用本地天气，请稍后重试。",
        "Received invalid weather data; using local weather.",
        "Try resyncing later.",
    ),
    WEATHER_CONDITION_UNKNOWN(
        "ERR-WTH-COND", AppErrorDomain.WEATHER,
        "当前天气现象暂未适配。",
        "已自动回退到相近画面表现。",
        "Current weather condition is not mapped yet.",
        "A nearby visual fallback is used.",
    ),
    WEATHER_CACHE_CLEAR(
        "ERR-WTH-CACHE", AppErrorDomain.WEATHER,
        "本地位置缓存未能清除。",
        "请点击重试清除缓存。",
        "Could not clear cached location.",
        "Tap Retry to clear it.",
    ),
    WEATHER_CANCELLED(
        "ERR-WTH-CANCEL", AppErrorDomain.WEATHER,
        "天气同步已取消。",
        "如需同步请再次点击刷新。",
        "Weather sync was cancelled.",
        "Tap Resync to start again.",
    ),
    WEATHER_UNKNOWN(
        "ERR-WTH-UNK", AppErrorDomain.WEATHER,
        "现实天气同步暂不可用，当前使用本地天气。",
        "请稍后点击重新同步。",
        "Live weather sync is unavailable; using local weather.",
        "Tap Resync later.",
    ),

    // --- Update (UPD) ---
    UPDATE_CHECK_FAILED(
        "ERR-UPD-CHECK", AppErrorDomain.UPDATE,
        "暂时无法检查更新。",
        "请确认网络畅通后重试。",
        "Could not check for updates right now.",
        "Check your internet connection and retry.",
    ),
    UPDATE_NO_ASSET(
        "ERR-UPD-ASSET", AppErrorDomain.UPDATE,
        "新版本暂未提供可验证的安装包。",
        "请稍后再检查或前往项目仓库查看。",
        "No verifiable installer package is available for this release yet.",
        "Check again later or visit the repository.",
    ),
    UPDATE_CHANNEL_RESTRICTED(
        "ERR-UPD-CHAN", AppErrorDomain.UPDATE,
        "当前安装通道仅提示公开更新，不自动下载替换。",
        "请通过原安装渠道获取更新。",
        "This build channel only notifies about public releases.",
        "Update through your original distribution channel.",
    ),
    UPDATE_NOT_NEWER(
        "ERR-UPD-OLD", AppErrorDomain.UPDATE,
        "检测到的版本不高于当前已安装版本。",
        "当前已是最新可用版本。",
        "The available release is not newer than your installed build.",
        "You are already up to date.",
    ),
    UPDATE_STORAGE(
        "ERR-UPD-STO", AppErrorDomain.UPDATE,
        "无法保存或读取更新下载记录。",
        "请检查存储空间后重试。",
        "Could not read or save the update download state.",
        "Check available storage and retry.",
    ),
    UPDATE_RECORD_INVALID(
        "ERR-UPD-REC", AppErrorDomain.UPDATE,
        "更新下载记录已损坏，不影响任务数据。",
        "请点击「重置下载记录」后重新下载。",
        "The update download record is corrupted; task data is unaffected.",
        "Tap Reset download record and download again.",
    ),
    UPDATE_TRANSFER(
        "ERR-UPD-DL", AppErrorDomain.UPDATE,
        "安装包下载中断。",
        "请检查网络连接和存储空间后重试。",
        "Update download did not finish.",
        "Check your network and free storage, then retry.",
    ),
    UPDATE_INTEGRITY(
        "ERR-UPD-SHA", AppErrorDomain.UPDATE,
        "更新安装包校验失败，文件可能不完整。",
        "请重新下载更新包。",
        "Update package integrity check failed.",
        "Download the update again.",
    ),
    UPDATE_IDENTITY(
        "ERR-UPD-ID", AppErrorDomain.UPDATE,
        "更新包的应用标识、版本或通道与当前应用不匹配。",
        "请通过正确发布通道下载。",
        "The update package ID, version, or channel does not match this app.",
        "Download from the matching release channel.",
    ),
    UPDATE_SIGNATURE(
        "ERR-UPD-SIG", AppErrorDomain.UPDATE,
        "更新包数字签名与当前应用不一致，已阻止安装。",
        "请仅从官方 GitHub Releases 下载安装包。",
        "Update package signature does not match; installation blocked.",
        "Download only from official GitHub Releases.",
    ),
    UPDATE_PERMISSION(
        "ERR-UPD-PERM", AppErrorDomain.UPDATE,
        "尚未授予安装未知来源应用的系统权限。",
        "请点击下方按钮允许方块钟安装更新。",
        "Permission to install packages from this source is not granted.",
        "Grant install permission below to continue.",
    ),
    UPDATE_INSTALLER(
        "ERR-UPD-INST", AppErrorDomain.UPDATE,
        "系统安装器暂不可用。",
        "请稍后重试安装。",
        "The system package installer is unavailable.",
        "Try installing again shortly.",
    ),
    UPDATE_CANCELLED(
        "ERR-UPD-CANCEL", AppErrorDomain.UPDATE,
        "更新检查或下载已取消。",
        "需要时可随时手动检查更新。",
        "Update check or download was cancelled.",
        "Check manually anytime when ready.",
    ),
}

data class AppError(val code: AppErrorCode) {
    val tag: String get() = code.tag

    fun cause(language: String): String = if (language == "en") code.enCause else code.zhCause

    fun action(language: String): String = if (language == "en") code.enAction else code.zhAction

    fun message(language: String, includeCode: Boolean = true): String {
        val body = if (language == "en") "${code.enCause} ${code.enAction}" else "${code.zhCause}${code.zhAction}"
        return if (includeCode) "$body [${code.tag}]" else body
    }

    fun summary(language: String, includeCode: Boolean = true): String {
        val cause = cause(language)
        return if (includeCode) "$cause [${code.tag}]" else cause
    }
}

object AppErrorMapper {
    fun isDiskFull(error: Throwable?): Boolean {
        var cur = error
        var depth = 0
        while (cur != null && depth++ < 10) {
            val simple = cur.javaClass.simpleName
            val msg = cur.message.orEmpty()
            if (simple == "SQLiteFullException" ||
                msg.contains("ENOSPC", ignoreCase = true) ||
                msg.contains("No space left", ignoreCase = true) ||
                msg.contains("database or disk is full", ignoreCase = true)
            ) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    fun isOutOfMemory(error: Throwable?): Boolean {
        var cur = error
        var depth = 0
        while (cur != null && depth++ < 10) {
            if (cur is OutOfMemoryError) return true
            cur = cur.cause
        }
        return false
    }

    fun fromThrowable(error: Throwable, fallback: AppErrorCode = AppErrorCode.STORAGE_WRITE_FAILED): AppError {
        if (isOutOfMemory(error)) return AppError(AppErrorCode.STORAGE_OOM)
        if (isDiskFull(error)) return AppError(AppErrorCode.STORAGE_DISK_FULL)
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth++ < 10) {
            when (cur) {
                is SSLException -> return AppError(AppErrorCode.CLOUD_TLS_FAILED)
                is SocketTimeoutException -> return AppError(AppErrorCode.CLOUD_TIMEOUT)
                is UnknownHostException, is ConnectException -> return AppError(AppErrorCode.CLOUD_OFFLINE)
            }
            cur = cur.cause
        }
        return AppError(fallback)
    }

    fun fromWorldFailure(
        throwable: Throwable? = null,
        gpuFailureCode: String? = null,
        status: String? = null,
        isRoom: Boolean = false,
    ): AppError {
        if (isRoom) {
            if (isOutOfMemory(throwable) || gpuFailureCode == "GPU_OOM") return AppError(AppErrorCode.WORLD_OOM)
            if (gpuFailureCode == "GPU_FENCE_TIMEOUT") return AppError(AppErrorCode.WORLD_GPU_TIMEOUT)
            return AppError(AppErrorCode.WORLD_STUDY_FAILED)
        }
        if (isOutOfMemory(throwable) || gpuFailureCode == "GPU_OOM") return AppError(AppErrorCode.WORLD_OOM)
        when (gpuFailureCode) {
            "GPU_FENCE_TIMEOUT" -> return AppError(AppErrorCode.WORLD_GPU_TIMEOUT)
            "GPU_FENCE_FAILED" -> return AppError(AppErrorCode.WORLD_GPU_FENCE)
            "GPU_INIT_FAILED" -> return AppError(AppErrorCode.WORLD_GPU_INIT)
            "GPU_SURFACE_FAILED" -> return AppError(AppErrorCode.WORLD_GPU_SURFACE)
            "GPU_UPDATE_FAILED" -> return AppError(AppErrorCode.WORLD_GPU_UPDATE)
            "GPU_FRAME_FAILED" -> return AppError(AppErrorCode.WORLD_GPU_FRAME)
            "GPU_INTERIOR_FAILED" -> return AppError(AppErrorCode.WORLD_STUDY_FAILED)
            "GPU_GLASS_FAILED" -> return AppError(AppErrorCode.WORLD_GLASS_FAILED)
        }
        var cur = throwable
        var depth = 0
        while (cur != null && depth++ < 10) {
            val simple = cur.javaClass.simpleName
            val msg = cur.message.orEmpty()
            if (simple == "ResourcePackException" || simple == "ResourceLibraryFailure" || simple == "ResourceAtlasException") {
                return AppError(AppErrorCode.WORLD_RESOURCE_PACK)
            }
            if (msg.contains("budget", ignoreCase = true) || msg.contains("Native instance", ignoreCase = true) ||
                msg.contains("Native geometry", ignoreCase = true) || msg.contains("Native texture", ignoreCase = true)
            ) {
                return AppError(AppErrorCode.WORLD_SCENE_BUDGET)
            }
            if (msg.contains("blueprint", ignoreCase = true) || msg.contains("source identity", ignoreCase = true) ||
                msg.contains("Missing qualified", ignoreCase = true)
            ) {
                return AppError(AppErrorCode.WORLD_BLUEPRINT_INVALID)
            }
            if (msg.contains("Resource selection", ignoreCase = true) || msg.contains("atlas", ignoreCase = true)) {
                return AppError(AppErrorCode.WORLD_RESOURCE_PACK)
            }
            cur = cur.cause
        }
        if (status == "NATIVE_UPDATE_ERROR") return AppError(AppErrorCode.WORLD_GPU_UPDATE)
        if (status?.startsWith("ERROR:") == true) {
            return if (status.contains("OutOfMemoryError")) AppError(AppErrorCode.WORLD_OOM)
            else AppError(AppErrorCode.WORLD_GPU_FRAME)
        }
        return AppError(AppErrorCode.WORLD_UNKNOWN)
    }

    fun fromBlueprint(code: String?, detailMessage: String? = null): AppError {
        val msg = detailMessage.orEmpty()
        val mapped = when (code) {
            "INPUT_TOO_LARGE" -> AppErrorCode.BP_FILE_TOO_LARGE
            "NBT_TOO_LARGE" -> AppErrorCode.BP_NBT_TOO_LARGE
            "NBT_LIMIT_EXCEEDED" -> AppErrorCode.BP_NBT_LIMIT
            "NOT_GZIP" -> AppErrorCode.BP_NOT_GZIP
            "INVALID_GZIP" -> AppErrorCode.BP_INVALID_GZIP
            "INVALID_NBT" -> if (msg.contains("exceeded", ignoreCase = true) || msg.contains("limit", ignoreCase = true)) {
                AppErrorCode.BP_NBT_LIMIT
            } else AppErrorCode.BP_INVALID_NBT
            "DIMENSIONS_EXCEEDED" -> AppErrorCode.BP_DIMENSIONS_EXCEEDED
            "VOXEL_LIMIT_EXCEEDED" -> AppErrorCode.BP_VOXEL_LIMIT
            "REGION_LIMIT_EXCEEDED" -> AppErrorCode.BP_REGION_LIMIT
            "VOLUME_LIMIT_EXCEEDED" -> AppErrorCode.BP_VOLUME_LIMIT
            "PALETTE_LIMIT_EXCEEDED" -> AppErrorCode.BP_PALETTE_LIMIT
            "EMPTY_SCHEMATIC" -> AppErrorCode.BP_EMPTY
            "LIMIT_EXCEEDED" -> when {
                msg.contains("dimensions", ignoreCase = true) -> AppErrorCode.BP_DIMENSIONS_EXCEEDED
                msg.contains("Output block count", ignoreCase = true) -> AppErrorCode.BP_VOXEL_LIMIT
                msg.contains("Region count", ignoreCase = true) -> AppErrorCode.BP_REGION_LIMIT
                msg.contains("volume", ignoreCase = true) -> AppErrorCode.BP_VOLUME_LIMIT
                msg.contains("Palette", ignoreCase = true) -> AppErrorCode.BP_PALETTE_LIMIT
                else -> AppErrorCode.BP_LIMIT_EXCEEDED
            }
            "INVALID_LITEMATIC" -> if (msg.contains("no non-air", ignoreCase = true) || msg.contains("no regions", ignoreCase = true)) {
                AppErrorCode.BP_EMPTY
            } else AppErrorCode.BP_INVALID_FORMAT
            "UNSUPPORTED_BLOCK_ENTITY_DATA" -> AppErrorCode.BP_UNSUPPORTED_ENTITY
            "BLUEPRINT_OOM", "OUT_OF_MEMORY" -> AppErrorCode.BP_OOM
            "BLUEPRINT_READ_FAILED" -> AppErrorCode.BP_READ_FAILED
            else -> AppErrorCode.BP_INVALID_FORMAT
        }
        return AppError(mapped)
    }

    fun fromDomainOrRequest(reason: String?): AppError? {
        if (reason.isNullOrBlank()) return null
        val mapped = when (reason) {
            "CLOUD_VIEW_ONLY" -> AppErrorCode.CLOUD_VIEW_ONLY
            "EXTERNAL_FOCUS_IN_PROGRESS" -> AppErrorCode.CLOUD_EXTERNAL_FOCUS
            "HABIT_BUILDING_SELECTION_REQUIRED" -> AppErrorCode.DOMAIN_HABIT_NEEDS_BLUEPRINT
            "PLAN_IN_PROGRESS" -> AppErrorCode.CLOUD_PLAN_IN_PROGRESS
            "PLAN_NOT_FOUND", "PLAN_NOT_READY", "PLAN_ROUNDS_CHANGED" -> AppErrorCode.CLOUD_PLAN_CHANGED
            "ORIGIN_ONLY" -> AppErrorCode.CLOUD_ORIGIN_ONLY
            "SHARED_FOCUS_REQUIRED" -> AppErrorCode.CLOUD_SHARED_FOCUS_REQUIRED
            "SHARED_FOCUS_DISABLED" -> AppErrorCode.CLOUD_SHARED_FOCUS_DISABLED
            "NETWORK_UNAVAILABLE" -> AppErrorCode.CLOUD_OFFLINE
            "REQUEST_TIMEOUT" -> AppErrorCode.CLOUD_TIMEOUT
            "TLS_UNAVAILABLE" -> AppErrorCode.CLOUD_TLS_FAILED
            "BUSY" -> AppErrorCode.STORAGE_BUSY
            "VIEW_NOT_READY", "STALE_CONTEXT" -> AppErrorCode.DOMAIN_VIEW_NOT_READY
            "OUT_OF_MEMORY" -> AppErrorCode.STORAGE_OOM
            "STORAGE_FULL", "SQLiteFullException" -> AppErrorCode.STORAGE_DISK_FULL
            "REVISION_CONFLICT", "DUPLICATE_IN_FLIGHT" -> AppErrorCode.STORAGE_CONFLICT
            "ACTIVE_FOCUS_PREVENTS_PROJECT_SWITCH" -> AppErrorCode.DOMAIN_ACTIVE_FOCUS_BLOCKS_SWITCH
            "UNREPORTED_FOCUS_PREVENTS_PROJECT_SWITCH" -> AppErrorCode.DOMAIN_UNREPORTED_BLOCKS_SWITCH
            "ACTIVE_FOCUS_PREVENTS_PROJECT_DELETION" -> AppErrorCode.DOMAIN_ACTIVE_FOCUS_BLOCKS_DELETE
            "FOCUS_ALREADY_ACTIVE" -> AppErrorCode.DOMAIN_FOCUS_ALREADY_ACTIVE
            "FOCUS_NOT_ACTIVE", "NO_ACTIVE_FOCUS" -> AppErrorCode.DOMAIN_FOCUS_NOT_ACTIVE
            "FOCUS_DEADLINE_PASSED" -> AppErrorCode.DOMAIN_FOCUS_DEADLINE_PASSED
            "PROJECT_NOT_FOUND", "PROJECT_DELETE_TARGET_MISMATCH" -> AppErrorCode.DOMAIN_PROJECT_NOT_FOUND
            "PROJECT_IS_MONUMENT" -> AppErrorCode.DOMAIN_PROJECT_IS_MONUMENT
            "SUBTASK_NOT_FOUND" -> AppErrorCode.DOMAIN_SUBTASK_NOT_FOUND
            "SUBTASK_STRUCTURE_LOCKED" -> AppErrorCode.DOMAIN_SUBTASK_LOCKED
            "SUBTASK_IN_USE" -> AppErrorCode.DOMAIN_SUBTASK_IN_USE
            "SUBTASK_HAS_HISTORY" -> AppErrorCode.DOMAIN_SUBTASK_HAS_HISTORY
            "SUBTASK_LAST_REQUIRED" -> AppErrorCode.DOMAIN_SUBTASK_LAST_REQUIRED
            "PROGRESS_CANNOT_DECREASE" -> AppErrorCode.DOMAIN_PROGRESS_DECREASE
            "DUPLICATE_ID" -> AppErrorCode.DOMAIN_DUPLICATE_ID
            "NOTE_TOO_LONG" -> AppErrorCode.DOMAIN_NOTE_TOO_LONG
            "NOTE_LIMIT_REACHED" -> AppErrorCode.DOMAIN_NOTE_LIMIT
            "BLUEPRINT_LIBRARY_FULL" -> AppErrorCode.DOMAIN_BLUEPRINT_LIBRARY_FULL
            "TROPHY_LIMIT_REACHED" -> AppErrorCode.DOMAIN_TROPHY_LIMIT
            "INVALID_DATE" -> AppErrorCode.DOMAIN_INVALID_DATE
            "INVALID_INPUT" -> AppErrorCode.DOMAIN_INVALID_INPUT
            "BACKUP_UNAVAILABLE" -> AppErrorCode.BACKUP_LIST_UNAVAILABLE
            "RESTORE_FAILED" -> AppErrorCode.BACKUP_RESTORE_FAILED
            "SAVE_FAILED" -> null
            else -> null
        }
        return mapped?.let(::AppError)
    }

    fun fromCloud(code: String?): AppError {
        val mapped = when (code) {
            "LOGIN_FAILED" -> AppErrorCode.CLOUD_LOGIN_FAILED
            "UNAUTHORIZED" -> AppErrorCode.CLOUD_UNAUTHORIZED
            "PASSWORD_LENGTH" -> AppErrorCode.CLOUD_PASSWORD_LENGTH
            "CURRENT_PASSWORD_INVALID" -> AppErrorCode.CLOUD_CURRENT_PASSWORD_INVALID
            "PASSWORD_UNCHANGED" -> AppErrorCode.CLOUD_PASSWORD_UNCHANGED
            "PASSWORD_MISMATCH" -> AppErrorCode.CLOUD_PASSWORD_MISMATCH
            "USERNAME_FORMAT" -> AppErrorCode.CLOUD_USERNAME_FORMAT
            "USERNAME_TAKEN" -> AppErrorCode.CLOUD_USERNAME_TAKEN
            "LOCAL_CREDENTIALS_UNAVAILABLE" -> AppErrorCode.CLOUD_LOCAL_CREDENTIALS_UNAVAILABLE
            "RATE_LIMIT" -> AppErrorCode.CLOUD_RATE_LIMIT
            "AUTH_BUSY" -> AppErrorCode.CLOUD_AUTH_BUSY
            "DEVICE_LIMIT" -> AppErrorCode.CLOUD_DEVICE_LIMIT
            "STORAGE_QUOTA" -> AppErrorCode.CLOUD_STORAGE_QUOTA
            "ASSET_TOO_LARGE" -> AppErrorCode.CLOUD_ASSET_TOO_LARGE
            "WORKSPACE_TOO_LARGE", "REQUEST_TOO_LARGE" -> AppErrorCode.CLOUD_WORKSPACE_TOO_LARGE
            "ENTITY_TOO_LARGE" -> AppErrorCode.CLOUD_ENTITY_TOO_LARGE
            "SERVER_BUSY" -> AppErrorCode.CLOUD_SERVER_BUSY
            "INTERNAL_ERROR", "REQUEST_FAILED" -> AppErrorCode.CLOUD_INTERNAL_ERROR
            "SYNC_CONFLICT", "PLAN_CONFLICT" -> AppErrorCode.CLOUD_SYNC_CONFLICT
            "DOMAIN_CONFLICT" -> AppErrorCode.CLOUD_DOMAIN_CONFLICT
            "LOCAL_SANDBOX_CONFLICT" -> AppErrorCode.CLOUD_SANDBOX_CONFLICT
            "CLOUD_SANDBOX_MODE_CHANGED" -> AppErrorCode.CLOUD_SANDBOX_MODE_CHANGED
            "CLOUD_SANDBOX_NEWER" -> AppErrorCode.CLOUD_SANDBOX_NEWER
            "WORKSPACE_REPLACED" -> AppErrorCode.CLOUD_WORKSPACE_REPLACED
            "WORKSPACE_UPGRADE_REQUIRED" -> AppErrorCode.CLOUD_WORKSPACE_UPGRADE_REQUIRED
            "CLIENT_UPDATE_REQUIRED" -> AppErrorCode.CLOUD_CLIENT_UPDATE_REQUIRED
            "EXECUTION_CHANGED", "EXECUTING_ELSEWHERE" -> AppErrorCode.CLOUD_EXECUTION_ELSEWHERE
            "CLOUD_VIEW_ONLY" -> AppErrorCode.CLOUD_VIEW_ONLY
            "BACKUP_NOT_SYNCED" -> AppErrorCode.CLOUD_BACKUP_NOT_SYNCED
            "NO_BACKUP" -> AppErrorCode.CLOUD_NO_BACKUP
            "BACKUP_CORRUPT" -> AppErrorCode.CLOUD_BACKUP_CORRUPT
            "ASSET_CORRUPT" -> AppErrorCode.CLOUD_ASSET_CORRUPT
            "MISSING_ASSET" -> AppErrorCode.CLOUD_MISSING_ASSET
            "EXTERNAL_FOCUS_IN_PROGRESS" -> AppErrorCode.CLOUD_EXTERNAL_FOCUS
            "EXTERNAL_FOCUS_OVERLAP" -> AppErrorCode.CLOUD_EXTERNAL_OVERLAP
            "SHARED_FOCUS_REQUIRED" -> AppErrorCode.CLOUD_SHARED_FOCUS_REQUIRED
            "SHARED_FOCUS_DISABLED" -> AppErrorCode.CLOUD_SHARED_FOCUS_DISABLED
            "PLAN_IN_PROGRESS" -> AppErrorCode.CLOUD_PLAN_IN_PROGRESS
            "PLAN_NOT_FOUND", "PLAN_NOT_READY", "PLAN_ROUNDS_CHANGED" -> AppErrorCode.CLOUD_PLAN_CHANGED
            "ORIGIN_ONLY" -> AppErrorCode.CLOUD_ORIGIN_ONLY
            "OFFLINE_ROUND_ALREADY_ENDED" -> AppErrorCode.CLOUD_OFFLINE_ENDED
            "FOCUS_OVERLAP" -> AppErrorCode.CLOUD_FOCUS_OVERLAP
            "CANCELLATION_REASON_REQUIRED" -> AppErrorCode.CLOUD_CANCEL_REASON_REQUIRED
            "FRIEND_NOT_FOUND" -> AppErrorCode.CLOUD_FRIEND_NOT_FOUND
            "FRIENDS_DISABLED" -> AppErrorCode.CLOUD_FRIENDS_DISABLED
            "INVITE_ALREADY_EXISTS" -> AppErrorCode.CLOUD_INVITE_EXISTS
            "READ_ONLY_FRIEND" -> AppErrorCode.CLOUD_READ_ONLY_FRIEND
            "TOO_MANY_INTEGRATIONS" -> AppErrorCode.CLOUD_TOO_MANY_INTEGRATIONS
            "SUBMISSION_PERMISSION" -> AppErrorCode.CLOUD_SUBMISSION_PERMISSION
            "SUBMISSION_QUOTA" -> AppErrorCode.CLOUD_SUBMISSION_QUOTA
            "SUBMISSION_FULL" -> AppErrorCode.CLOUD_SUBMISSION_FULL
            "SUBMISSION_TOO_LARGE" -> AppErrorCode.CLOUD_SUBMISSION_TOO_LARGE
            "INVALID_BLUEPRINT", "SUBMISSION_TITLE" -> AppErrorCode.CLOUD_SUBMISSION_INVALID
            "SUBMISSION_NOT_PENDING" -> AppErrorCode.CLOUD_SUBMISSION_NOT_PENDING
            "LOCAL_CHANGED" -> AppErrorCode.CLOUD_LOCAL_CHANGED
            "CLOUD_EMPTY" -> AppErrorCode.CLOUD_EMPTY
            "CLOUD_DEVICE_MEMORY_LIMIT", "OUT_OF_MEMORY" -> AppErrorCode.CLOUD_DEVICE_OOM
            "CLOUD_ASSET_DIGEST", "CLOUD_PACKAGE_DIGEST", "CLOUD_RESPONSE_TOO_LARGE" -> AppErrorCode.CLOUD_DIGEST_MISMATCH
            "REQUEST_TIMEOUT" -> AppErrorCode.CLOUD_TIMEOUT
            "TLS_UNAVAILABLE" -> AppErrorCode.CLOUD_TLS_FAILED
            "NETWORK_UNAVAILABLE" -> AppErrorCode.CLOUD_OFFLINE
            else -> AppErrorCode.CLOUD_UNKNOWN
        }
        return AppError(mapped)
    }

    fun fromResource(code: String?, forWorld: Boolean = false): AppError {
        val mapped = when (code) {
            "RESOURCE_INPUT_TOO_LARGE", "INPUT_TOO_LARGE" -> AppErrorCode.RESOURCE_SIZE_LIMIT
            "RESOURCE_NO_USABLE_ASSETS" -> AppErrorCode.RESOURCE_NO_USABLE_ASSETS
            "MISSING_PACK_MCMETA" -> AppErrorCode.RESOURCE_MISSING_MCMETA
            "INVALID_PACK_MCMETA" -> AppErrorCode.RESOURCE_INVALID_MCMETA
            "INVALID_ZIP" -> AppErrorCode.RESOURCE_INVALID_ZIP
            "ENCRYPTED_ENTRY" -> AppErrorCode.RESOURCE_ENCRYPTED_ZIP
            "ZIP64_UNSUPPORTED" -> AppErrorCode.RESOURCE_ZIP64_UNSUPPORTED
            "UNSUPPORTED_COMPRESSION" -> AppErrorCode.RESOURCE_COMPRESSION_UNSUPPORTED
            "UNSAFE_PATH", "RESOURCE_INVALID_PATH", "RESOURCE_INVALID_ID" -> AppErrorCode.RESOURCE_UNSAFE_PATH
            "DUPLICATE_PATH" -> AppErrorCode.RESOURCE_DUPLICATE_PATH
            "CASE_COLLISION" -> AppErrorCode.RESOURCE_CASE_COLLISION
            "TOO_MANY_FILES" -> AppErrorCode.RESOURCE_TOO_MANY_FILES
            "FILE_TOO_LARGE" -> AppErrorCode.RESOURCE_FILE_TOO_LARGE
            "TOTAL_UNCOMPRESSED_TOO_LARGE" -> AppErrorCode.RESOURCE_UNCOMPRESSED_TOO_LARGE
            "RESOURCE_LIBRARY_FULL" -> AppErrorCode.RESOURCE_LIBRARY_FULL
            "RESOURCE_CONTENT_MISSING", "RESOURCE_CONTENT_INVALID", "RESOURCE_NOT_FOUND" -> AppErrorCode.RESOURCE_CONTENT_MISSING
            "RESOURCE_STORAGE_UNAVAILABLE", "RESOURCE_INDEX_COMMIT_UNCONFIRMED" -> AppErrorCode.RESOURCE_STORAGE_UNAVAILABLE
            "ATLAS_TOO_LARGE", "TOO_MANY_PAGES", "INVALID_LIMITS" -> AppErrorCode.RESOURCE_ATLAS_TOO_LARGE
            "TOO_MANY_TEXTURES", "DUPLICATE_TEXTURE_ID" -> AppErrorCode.RESOURCE_TOO_MANY_TEXTURES
            "INVALID_PNG_PIXELS", "INVALID_ANIMATION" -> AppErrorCode.RESOURCE_INVALID_TEXTURE
            "RESOURCE_OOM", "OUT_OF_MEMORY" -> AppErrorCode.RESOURCE_OOM
            else -> if (forWorld) AppErrorCode.RESOURCE_WORLD_FAILED else AppErrorCode.RESOURCE_OPERATION_FAILED
        }
        return AppError(mapped)
    }

    fun fromAudio(code: String?, playback: Boolean = false): AppError {
        val mapped = when (code) {
            "AUDIO_LIBRARY_FULL" -> AppErrorCode.AUDIO_LIBRARY_FULL
            "AUDIO_TOO_LARGE" -> AppErrorCode.AUDIO_TOO_LARGE
            "AUDIO_INVALID_MEDIA" -> AppErrorCode.AUDIO_INVALID_MEDIA
            "AUDIO_CONTENT_MISSING", "AUDIO_CONTENT_INVALID", "AUDIO_NOT_FOUND" -> AppErrorCode.AUDIO_CONTENT_MISSING
            "AUDIO_STORAGE_UNAVAILABLE", "AUDIO_INDEX_UNCONFIRMED" -> AppErrorCode.AUDIO_STORAGE_UNAVAILABLE
            "AUDIO_START_FAILED" -> AppErrorCode.AUDIO_START_FAILED
            "AUDIO_FOCUS_DENIED" -> AppErrorCode.AUDIO_FOCUS_DENIED
            "AUDIO_DECODE_FAILED" -> AppErrorCode.AUDIO_DECODE_FAILED
            else -> if (playback) AppErrorCode.AUDIO_PLAYBACK_FAILED else AppErrorCode.AUDIO_LIBRARY_FAILED
        }
        return AppError(mapped)
    }

    fun fromWeather(wire: String?): AppError {
        val mapped = when (wire) {
            "location_permission_denied" -> AppErrorCode.WEATHER_LOCATION_PERMISSION
            "location_services_disabled" -> AppErrorCode.WEATHER_LOCATION_OFF
            "location_unavailable" -> AppErrorCode.WEATHER_LOCATION_UNAVAILABLE
            "direct_consent_required" -> AppErrorCode.WEATHER_CONSENT_REQUIRED
            "weather_login_required" -> AppErrorCode.WEATHER_LOGIN_REQUIRED
            "weather_token_unavailable" -> AppErrorCode.WEATHER_TOKEN_UNAVAILABLE
            "provider_unavailable" -> AppErrorCode.WEATHER_PROVIDER_UNAVAILABLE
            "not_configured" -> AppErrorCode.WEATHER_NOT_CONFIGURED
            "signing_identity_unavailable" -> AppErrorCode.WEATHER_SIGNING_UNAVAILABLE
            "authentication_failed", "security_restriction", "access_denied" -> AppErrorCode.WEATHER_ACCESS_DENIED
            "quota_exhausted", "billing_issue", "account_suspended", "rate_limited" -> AppErrorCode.WEATHER_QUOTA_LIMITED
            "invalid_host", "api_path_not_found", "api_deprecated" -> AppErrorCode.WEATHER_API_CONFIG
            "network_unavailable" -> AppErrorCode.WEATHER_OFFLINE
            "request_timeout" -> AppErrorCode.WEATHER_TIMEOUT
            "tls_unavailable" -> AppErrorCode.WEATHER_TLS_FAILED
            "invalid_response", "unsupported_response_encoding", "response_too_large" -> AppErrorCode.WEATHER_DATA_INVALID
            "unknown_condition" -> AppErrorCode.WEATHER_CONDITION_UNKNOWN
            "cache_clear_failed" -> AppErrorCode.WEATHER_CACHE_CLEAR
            "request_cancelled" -> AppErrorCode.WEATHER_CANCELLED
            else -> AppErrorCode.WEATHER_UNKNOWN
        }
        return AppError(mapped)
    }

    fun fromUpdate(problemName: String?): AppError {
        val mapped = when (problemName) {
            "CHECK" -> AppErrorCode.UPDATE_CHECK_FAILED
            "DESCRIPTOR" -> AppErrorCode.UPDATE_NO_ASSET
            "CHANNEL" -> AppErrorCode.UPDATE_CHANNEL_RESTRICTED
            "NOT_NEWER" -> AppErrorCode.UPDATE_NOT_NEWER
            "STORAGE" -> AppErrorCode.UPDATE_STORAGE
            "RECORD_INVALID" -> AppErrorCode.UPDATE_RECORD_INVALID
            "TRANSFER" -> AppErrorCode.UPDATE_TRANSFER
            "INTEGRITY" -> AppErrorCode.UPDATE_INTEGRITY
            "IDENTITY" -> AppErrorCode.UPDATE_IDENTITY
            "SIGNATURE" -> AppErrorCode.UPDATE_SIGNATURE
            "PERMISSION" -> AppErrorCode.UPDATE_PERMISSION
            "INSTALLER" -> AppErrorCode.UPDATE_INSTALLER
            "CANCELLED" -> AppErrorCode.UPDATE_CANCELLED
            else -> AppErrorCode.UPDATE_CHECK_FAILED
        }
        return AppError(mapped)
    }
}
