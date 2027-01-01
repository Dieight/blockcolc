package com.blockcolc.preview.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.*
import com.blockcolc.preview.*
import com.blockcolc.preview.world.automaticQuality

private val SETTINGS_GROUP_IDS = listOf("appearance", "world", "timing", "extras", "account", "advanced")

@Composable fun NativeSettingsPage(
    s:WorkspaceUiState,
    runtime:WorkspaceActions,
    onTutorial:()->Unit,
    onAbout:()->Unit,
    onImport:()->Unit,
    onExport:()->Unit,
    audioSettings:@Composable ()->Unit={},
    weatherSettings:@Composable ()->Unit={},
    debugSettings:@Composable ()->Unit={},
    resourceSettings:@Composable ()->Unit={},
    notificationSettings:@Composable ()->Unit={},
    blueprintSettings:@Composable ()->Unit={},
    cloudSettings:@Composable ()->Unit={},
    updateSettings:@Composable ()->Unit={},
    requestedEntryId:String?=null,
    onRequestedEntryConsumed:()->Unit={},
){
    val ui=LocalNativeUi.current;val prefs=s.preferences;val workspace=s.workspace?:return
    val domain=rememberNativeRequest(s)
    val settlement=rememberNativeRequest(s)
    val backdrop=LocalNativeBackdrop.current
    val worldMode=backdrop?.takeUnless{it.worldSettingFailed}?.requestedNarrative?:prefs.worldDisplayMode
    val singleMode=worldMode=="single"
    fun command(value:WorkspaceMutation){domain.submit{runtime.dispatch(value,it)}}
    fun update(change:(ClientPreferences)->ClientPreferences)=runtime.updatePreferences(change)
    val jump=remember{SettingsJump()}
    val layout=LocalNativeWindowLayout.current
    val masterDetail=layout.useMasterDetailSettings
    var selectedGroup by rememberNativePageState("settings/selectedGroup"){SETTINGS_GROUP_IDS.first()}
    LaunchedEffect(requestedEntryId){
        if(requestedEntryId!=null){
            val matched=SettingsCatalog.entries.firstOrNull{it.id==requestedEntryId}
            if(matched!=null){
                selectedGroup=matched.group
                jump.go(matched)
            }else if(requestedEntryId in SETTINGS_GROUP_IDS){
                selectedGroup=requestedEntryId
            }
            onRequestedEntryConsumed()
        }
    }
    LaunchedEffect(jump.serial){
        val targetGroup=jump.target?.group
        if(targetGroup!=null&&targetGroup in SETTINGS_GROUP_IDS)selectedGroup=targetGroup
    }

    @Composable fun renderGroup(groupId:String){
        when(groupId){
            "appearance" -> NativeSection(ui.text(SettingsCatalog.group("appearance").title)){
            NativeSettingSlider("液态玻璃",prefs.focusGlassTransparency,0,100,!s.preferencesReadFailed,saving=s.preferencesSaving,error=s.message){n->update{it.copy(focusGlassTransparency=n)}}
            NativeSeparator()
            NativeSettingAnchor("主题"){
                NativeSettingsOptionTitle(ui.text("主题"))
                NativeSegments(listOf("system" to ui.text("跟随系统"),"light" to ui.text("浅色"),"dark" to ui.text("深色")),prefs.themeMode,{v->update{it.copy(themeMode=v)}},!s.preferencesReadFailed)
            }
            NativeSeparator()
            NativeSettingAnchor("界面语言"){
                NativeSettingsOptionTitle(ui.text("界面语言"))
                NativeSegments(listOf("zh-CN" to "简体中文","en" to "English"),prefs.language,{v->update{it.copy(language=v)}},!s.preferencesReadFailed)
            }
            NativeSeparator()
            NativeSettingAnchor("字体"){
                NativeSettingsOptionTitle(ui.text("字体"))
                val pixelFont=remember{androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(com.blockcolc.preview.R.font.fusion_pixel_12px_zh_hans,androidx.compose.ui.text.font.FontWeight.Normal))}
                val baseLabel=MaterialTheme.typography.labelLarge
                val pixelStyle=remember(pixelFont,baseLabel){baseLabel.copy(fontFamily=pixelFont,fontWeight=androidx.compose.ui.text.font.FontWeight.Normal,fontSynthesis=androidx.compose.ui.text.font.FontSynthesis.None)}
                val systemStyle=remember(baseLabel){baseLabel.copy(fontFamily=androidx.compose.ui.text.font.FontFamily.Default,fontWeight=androidx.compose.ui.text.font.FontWeight.Normal,fontSynthesis=androidx.compose.ui.text.font.FontSynthesis.All)}
                val mixedLabel=ui.text("混合字体")
                val mixedAnnotated=remember(mixedLabel,pixelFont,ui.language){
                    val splitAt=(if(ui.language=="en")(mixedLabel.length+1)/2 else mixedLabel.length/2).coerceIn(1,mixedLabel.length)
                    androidx.compose.ui.text.buildAnnotatedString{
                        pushStyle(androidx.compose.ui.text.SpanStyle(fontFamily=pixelFont,fontWeight=androidx.compose.ui.text.font.FontWeight.Normal,fontSynthesis=androidx.compose.ui.text.font.FontSynthesis.None))
                        append(mixedLabel.substring(0,splitAt))
                        pop()
                        pushStyle(androidx.compose.ui.text.SpanStyle(fontFamily=androidx.compose.ui.text.font.FontFamily.Default,fontWeight=androidx.compose.ui.text.font.FontWeight.Normal,fontSynthesis=androidx.compose.ui.text.font.FontSynthesis.All))
                        append(mixedLabel.substring(splitAt))
                        pop()
                    }
                }
                NativeSegments(
                    listOf("pixel" to ui.text("像素字体"),"system" to ui.text("系统字体"),"mixed" to mixedLabel),
                    prefs.fontStyle,
                    {v->update{it.copy(fontStyle=v)}},
                    !s.preferencesReadFailed,
                    optionTextStyles=mapOf("pixel" to pixelStyle,"system" to systemStyle,"mixed" to systemStyle),
                    optionAnnotatedLabels=mapOf("mixed" to mixedAnnotated),
                )
            }
            NativeSeparator()
            NativeSettingAnchor("极简模式"){NativeToggle(ui.text("极简模式"),value=prefs.minimalMode,enabled=!s.preferencesReadFailed){v->update{it.copy(minimalMode=v)}}}
        }
            "world" -> NativeSection(ui.text(SettingsCatalog.group("world").title)){
            LaunchedEffect(s.preferencesSaving,s.message,prefs.worldDisplayMode,prefs.singleBuildingBackdrop){
                if(!s.preferencesSaving&&s.message!=null){
                    if(backdrop?.requestedNarrative!=null&&backdrop.requestedNarrative!=prefs.worldDisplayMode)backdrop.requestedNarrative=null
                    if(backdrop?.requestedBackdrop!=null&&backdrop.requestedBackdrop!=prefs.singleBuildingBackdrop)backdrop.requestedBackdrop=null
                }
            }
            NativeSettingAnchor("世界展示"){
                NativeSettingsOptionTitle(ui.text("世界展示")){
                    if(backdrop?.requestedNarrative!=null&&!backdrop.worldSettingFailed)WorldSettingProgress()
                }
                NativeSegments(
                    listOf("settlement" to ui.text("大世界"),"single" to ui.text("单体")),
                    worldMode,
                    {v->
                        if(v!=worldMode){
                            backdrop?.requestedNarrative=v
                            update{it.copy(worldDisplayMode=v)}
                        }
                    },
                    !s.preferencesReadFailed,
                    icons=mapOf("settlement" to "map","single" to "cube"),
                )
            }
            NativeSeparator()
            NativeSettingAnchor("单体背景"){
                val enabled=singleMode&&!s.preferencesReadFailed
                NativeSettingsOptionTitle(ui.text("单体背景"),enabled){
                    if(backdrop?.requestedBackdrop!=null&&!backdrop.worldSettingFailed)WorldSettingProgress()
                }
                NativeSegments(
                    listOf("maquette" to ui.text("展台"),"sky" to ui.text("天光")),
                    prefs.singleBuildingBackdrop,
                    {v->
                        if(v!=prefs.singleBuildingBackdrop){
                            backdrop?.requestedBackdrop=v
                            update{it.copy(singleBuildingBackdrop=v)}
                        }
                    },
                    enabled,
                )
            }
            NativeSeparator()
            NativeSettingAnchor("聚落环境"){
                val enabled=!singleMode&&!s.preferencesReadFailed
                val pending=settlement.busy||backdrop?.preparingSettlement==true||
                    backdrop?.let{it.requestedSettlement!=null&&!it.worldSettingFailed}==true
                LaunchedEffect(settlement.error){if(settlement.error!=null)backdrop?.requestedSettlement=null}
                NativeSettingsOptionTitle(ui.text("聚落环境"),enabled){
                    if(pending)WorldSettingProgress()
                }
                NativeSegments(listOf("classic-island" to ui.text("空岛"),"natural-valley" to ui.text("山谷"),"ocean-island" to ui.text("海岛"),"mosaic-coast" to ui.text("海岸")),workspace.settings.environment,{v->
                    if(v!=workspace.settings.environment)settlement.submit{
                        backdrop?.requestedSettlement=v
                        runtime.dispatch(WorkspaceMutation.Environment(v),it)
                    }
                },enabled&&!settlement.busy&&!s.busy)
                NativeRequestError(settlement)
            }
            NativeSeparator()
            NativeSettingAnchor("光影质量"){
                val context=LocalContext.current
                val automatic=remember(context){automaticQuality(context)}
                val tiers=listOf("auto" to ui.text("自动"),"paper" to ui.text("纸雕"),"performance" to ui.text("流畅"),"balanced" to ui.text("均衡"),"cinematic" to ui.text("精致"))
                var selectedQuality by remember{mutableStateOf<String?>(null)}
                var qualityFailure by remember{mutableStateOf<String?>(null)}
                LaunchedEffect(prefs.lightingQuality,s.preferencesSaving,s.message){
                    if(selectedQuality==prefs.lightingQuality)selectedQuality=null
                    else if(selectedQuality!=null&&s.message!=null&&!s.preferencesSaving){
                        qualityFailure=s.message
                        selectedQuality=null
                        backdrop?.requestedQuality=null
                    }
                }
                NativeSettingsOptionTitle(ui.text("光影质量")){
                    if(selectedQuality!=null||backdrop?.preparingQuality==true||
                        backdrop?.let{it.requestedQuality!=null&&!it.worldSettingFailed}==true)WorldSettingProgress()
                    NativeInfoAction(ui.text("光影质量")){
                        Column(Modifier.widthIn(max=304.dp).padding(horizontal=16.dp,vertical=8.dp),
                            verticalArrangement=Arrangement.spacedBy(NativeOptionSpacing)){
                            val explanations=listOf(
                                ui.text("根据设备内存和图形能力选择。本机：{0}。",tiers.first{it.first==automatic}.second),
                                ui.text("用纸雕色块表现世界，渲染负担最低。"),
                                ui.text("保留立体光影，减少云层和特效细节。"),
                                ui.text("云层和阴影更丰富，画质与性能折中。"),
                                ui.text("最完整的云层、阴影和光照细节。"),
                            )
                            for((tier,summary)in tiers.zip(explanations)){
                                Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
                                    Text(tier.second,style=MaterialTheme.typography.bodyMedium)
                                    Text(summary,style=MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                NativeSegments(tiers,prefs.lightingQuality,{v->
                    if(v!=prefs.lightingQuality){
                        qualityFailure=null
                        selectedQuality=v
                        backdrop?.requestedQuality=if(v=="auto")automatic else v
                        update{it.copy(lightingQuality=v)}
                    }
                },!s.preferencesReadFailed&&selectedQuality==null)
                qualityFailure?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
            }
            if(backdrop?.worldSettingFailed==true){
                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Text(ui.text("世界暂未准备好"),Modifier.weight(1f),color=MaterialTheme.colorScheme.error)
                        NativeIconAction(ui.text("重试"),"reset",backdrop.retryWorld)
                    }
                    backdrop.worldErrorDetail?.let{detail->
                        Text(detail.message(ui.language),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
            NativeSeparator()
            NativeSettingAnchor("施工轮廓"){
                NativeSettingsOptionTitle(ui.text("施工轮廓"))
                NativeSegments(listOf("off" to ui.text("关闭"),"current" to ui.text("当前"),"all" to ui.text("全部")),prefs.constructionOutlineVisibility,{v->update{it.copy(constructionOutlineVisibility=v)}},!s.preferencesReadFailed)
            }
            NativeSeparator()
            NativeSettingGroup("世界色彩",trailing={NativeIconAction(ui.text("恢复默认"),"reset",{update{it.copy(worldColorAdjustment=WorldColor())}},enabled=!s.preferencesReadFailed)}){
                NativeSettingSlider("饱和度",prefs.worldColorAdjustment.saturation,50,150,!s.preferencesReadFailed,saving=s.preferencesSaving,error=s.message,collapsible=false){n->update{it.copy(worldColorAdjustment=it.worldColorAdjustment.copy(saturation=n))}}
                NativeSettingSlider("亮度",prefs.worldColorAdjustment.brightness,80,120,!s.preferencesReadFailed,saving=s.preferencesSaving,error=s.message,collapsible=false){n->update{it.copy(worldColorAdjustment=it.worldColorAdjustment.copy(brightness=n))}}
                NativeSettingSlider("对比度",prefs.worldColorAdjustment.contrast,80,120,!s.preferencesReadFailed,saving=s.preferencesSaving,error=s.message,collapsible=false){n->update{it.copy(worldColorAdjustment=it.worldColorAdjustment.copy(contrast=n))}}
            }
            NativeSeparator()
            NativeSettingAnchor("同步现实天气"){weatherSettings()}
            NativeSeparator()
            blueprintSettings()
            NativeSeparator()
            resourceSettings()
        }
            "timing" -> NativeSection(ui.text(SettingsCatalog.group("timing").title)){
            NativeSettingGroup("普通任务",ui.text("{0} 分钟",prefs.focusMinutes)){
                NativeNumber(ui.text("专注时长（分钟）"),prefs.focusMinutes,1..180,!s.preferencesReadFailed){n->update{it.copy(focusMinutes=n)}}
            }
            NativeSeparator()
            NativeSettingGroup("习惯任务",ui.text("{0} 分钟 · {1} 轮",prefs.habitFocusMinutes,prefs.habitTargetRounds)){
                NativeNumber(ui.text("专注时长（分钟）"),prefs.habitFocusMinutes,1..180,!s.preferencesReadFailed){n->update{it.copy(habitFocusMinutes=n)}}
                NativeNumber(ui.text("建筑轮次"),prefs.habitTargetRounds,10..30,!s.preferencesReadFailed){n->update{it.copy(habitTargetRounds=n)}}
            }
            NativeSeparator()
            NativeSettingAnchor("休息时长"){NativeNumber(ui.text("休息时长（分钟）"),prefs.breakMinutes,0..60,!s.preferencesReadFailed){n->update{it.copy(breakMinutes=n)}}}
            NativeSeparator()
            NativeSettingAnchor("自动连续专注"){NativeToggle(ui.text("自动连续专注"),value=prefs.autoContinueFocus,enabled=!s.preferencesReadFailed,trailing={
                NativeInfoAction(ui.text("自动连续专注"),ui.text("多轮计划休息结束后自动进入下一轮专注。"))
            }){v->update{it.copy(autoContinueFocus=v)}}}
            NativeSeparator()
            NativeSettingAnchor("自动续专注时间"){NativeToggle(ui.text("自动续专注时间"),value=prefs.autoExtendFocus,enabled=!s.preferencesReadFailed,trailing={
                NativeInfoAction(ui.text("自动续专注时间"),ui.text("计划结束后不立即结算，继续正计时记录加时。"))
            }){v->update{it.copy(autoExtendFocus=v)}}}
            NativeSeparator()
            NativeSettingAnchor("汇报时留一句话"){NativeToggle(ui.text("汇报时留一句话"),value=prefs.reportNoteEnabled,enabled=!s.preferencesReadFailed,trailing={
                NativeInfoAction(ui.text("汇报时留一句话"),ui.text("在专注汇报中显示「给下次留一句话」输入框。"))
            }){v->update{it.copy(reportNoteEnabled=v)}}}
            NativeSeparator()
            NativeSettingGroup("计时闹钟"){NativePhaseAlarmSettings()}
            NativeSeparator()
            NativeSettingGroup("专注完整性"){
                val integrity=workspace.settings.integrity
                val available=!domain.busy&&!s.busy
                NativeToggle(ui.text("启用专注完整性"),value=integrity.enabled,enabled=available){v->command(WorkspaceMutation.Integrity(v,integrity.excursions,integrity.thresholdSeconds))}
                NativeSeparator()
                NativeNumber(ui.text("有效离开次数"),integrity.excursions,1..5,available&&integrity.enabled){n->command(WorkspaceMutation.Integrity(true,n,integrity.thresholdSeconds))}
                NativeNumber(ui.text("离开阈值（秒）"),integrity.thresholdSeconds,1..60,available&&integrity.enabled){n->command(WorkspaceMutation.Integrity(true,integrity.excursions,n))}
            }
            NativeSeparator()
            NativeSettingAnchor("计划专注日"){
                Text(ui.text("计划专注日"),Modifier.padding(top=8.dp,bottom=12.dp),style=MaterialTheme.typography.bodyLarge)
                Row(Modifier.fillMaxWidth()){
                    for(day in 0..6){
                        val planned=day !in workspace.settings.restWeekdays
                        val canUncheck=!planned || workspace.settings.restWeekdays.size<6
                        val clickableEnabled=!domain.busy&&!s.busy&&canUncheck
                        val label=ui.text(listOf("周日","周一","周二","周三","周四","周五","周六")[day])
                        val interaction=remember{androidx.compose.foundation.interaction.MutableInteractionSource()}
                        Column(
                            Modifier
                                .weight(1f)
                                .heightIn(min=48.dp)
                                .clickable(enabled=clickableEnabled,role=Role.Checkbox,interactionSource=interaction,indication=null){
                                    val rests=workspace.settings.restWeekdays.toMutableSet();if(planned)rests.add(day)else rests.remove(day)
                                    if(rests.size<7)command(WorkspaceMutation.Calendar(workspace.settings.timeZone,rests.sorted()))
                                }
                                .nativePressMotion(interaction,clickableEnabled)
                                .semantics{toggleableState=androidx.compose.ui.state.ToggleableState(planned)},
                            horizontalAlignment=Alignment.CenterHorizontally,
                        ){
                            Text(
                                label,
                                style=MaterialTheme.typography.bodySmall,
                                color=if(planned)MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=0.55f),
                            )
                            if(planned)Box(Modifier.padding(top=4.dp).size(4.dp).background(MaterialTheme.colorScheme.primary))
                            else Spacer(Modifier.height(8.dp))
                        }
                    }
                }
            }
            NativeSeparator()
            NativeSettingAnchor("返回专注提醒"){NativeToggle(ui.text("返回专注提醒"),value=prefs.returnToFocusReminders,enabled=!s.preferencesReadFailed){v->update{it.copy(returnToFocusReminders=v)}}}
            NativeSeparator()
            NativeSettingGroup("通知与后台"){notificationSettings()}
            NativeRequestError(domain)
        }
            "extras" -> NativeSection(ui.text(SettingsCatalog.group("extras").title)){
            NativeSettingAnchor("简易便签"){NativeToggle(ui.text("简易便签"),value=prefs.quickNotesEnabled,enabled=!s.preferencesReadFailed){v->update{it.copy(quickNotesEnabled=v)}}}
            NativeSeparator()
            LocalDateCountdownPreference.current?.let{
                NativeCountdownSettings(it, s, runtime)
                NativeSeparator()
            }
            audioSettings()
            NativeSeparator()
            NativeSettingGroup("生日祝福"){
                val birthday=workspace.settings.birthday
                val currentYear=workspace.today.take(4)
                val receivedThisYear=remember(workspace.memories.rewards,currentYear){
                    workspace.memories.rewards.any{it.kind==com.blockcolc.presentation.WorldAssetKind.BIRTHDAY&&it.date.startsWith(currentYear)}
                }
                var sheet by remember{mutableStateOf<NativeDateDraft?>(null)}
                val birthdaySave=rememberNativeRequest(s){sheet=null}
                Row(
                    Modifier.fillMaxWidth().padding(bottom=4.dp),
                    verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(10.dp),
                ){
                    NativeHolidayPixelIcon("生日蛋糕",Modifier.size(22.dp))
                    Text(
                        ui.text(if(receivedThisYear)"今年的生日小蛋糕已送达聚落。" else "开启后，生日当天打开方块钟会在聚落收到专属生日小蛋糕。"),
                        Modifier.weight(1f),
                        style=MaterialTheme.typography.bodySmall,
                        color=if(receivedThisYear)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                NativeToggle(ui.text("启用生日祝福"),value=birthday.enabled,enabled=!birthdaySave.busy&&!s.busy){v->
                    val month=birthday.month;val day=birthday.day
                    when{
                        !v->birthdaySave.submit{runtime.dispatch(WorkspaceMutation.Birthday(false,month?:1,day?:1),it)}
                        month!=null&&day!=null->birthdaySave.submit{runtime.dispatch(WorkspaceMutation.Birthday(true,month,day),it)}
                        else->{val today=runCatching{java.time.LocalDate.parse(workspace.today)}.getOrElse{java.time.LocalDate.now()};sheet=NativeDateDraft(null,today.monthValue,today.dayOfMonth)}
                    }
                }
                val savedMonth=birthday.month;val savedDay=birthday.day
                if(birthday.enabled&&savedMonth!=null&&savedDay!=null){
                    NativeSeparator()
                    NativeSettingLink(ui.text("日期"),{sheet=NativeDateDraft(null,savedMonth,savedDay)},value="%02d / %02d".format(savedMonth,savedDay),
                        modifier=Modifier.testTag("birthday-date"))
                }
                if(sheet==null)NativeRequestError(birthdaySave)
                NativeDateSheet(sheet,ui.text("生日祝福"),{if(!birthdaySave.busy)sheet=null},
                    pending=birthdaySave.busy,feedback={NativeRequestError(birthdaySave)}){draft->
                    birthdaySave.submit{runtime.dispatch(WorkspaceMutation.Birthday(true,draft.month,draft.day),it)}
                }
            }
        }
            "account" -> NativeSection(ui.text(SettingsCatalog.group("account").title)){
            NativeSettingAnchor("账户与云同步"){cloudSettings()}
        }
            else -> NativeSection(ui.text(SettingsCatalog.group("advanced").title)){
            NativeBackups(s,runtime,onImport,onExport)
            NativeSeparator()
            NativeSettingAnchor("画面调试"){debugSettings()}
            NativeSeparator()
            NativeSettingAnchor("新手教程"){NativeSettingLink(ui.text("新手教程"),onTutorial)}
            NativeSeparator()
            NativeSettingAnchor("自动检查并下载更新"){NativeToggle(ui.text("自动检查并下载更新"),value=prefs.autoCheckUpdates,enabled=!s.preferencesReadFailed){v->update{it.copy(autoCheckUpdates=v)}}}
            NativeSeparator()
            NativeSettingAnchor("更新渠道"){updateSettings()}
            NativeSeparator()
            NativeSettingAnchor("关于"){NativeSettingLink(ui.text("关于"),onAbout)}
        }
        }
    }

    CompositionLocalProvider(LocalSettingsJump provides jump,LocalNativeSettingsActions provides true){
    if(masterDetail){
        val compactLandscape=layout.windowClass==NativeWindowClass.PHONE_LANDSCAPE
        val colors=MaterialTheme.colorScheme
        val masterScroll=rememberScrollState()
        val detailScroll=rememberScrollState()
        val context=LocalContext.current
        LaunchedEffect(selectedGroup){
            if(jump.target?.group!=selectedGroup)detailScroll.scrollTo(0)
        }
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter){
            Row(
                Modifier.fillMaxSize().widthIn(max=layout.maxTwoPaneWidth)
                    .padding(horizontal=layout.pageHorizontalPadding),
                horizontalArrangement=Arrangement.spacedBy(if(compactLandscape)16.dp else 24.dp),
            ){
                Column(
                    Modifier
                        .width(if(compactLandscape)212.dp else 248.dp)
                        .fillMaxHeight()
                        .verticalScroll(masterScroll)
                        .padding(top=6.dp,bottom=28.dp),
                    verticalArrangement=Arrangement.spacedBy(10.dp),
                ){
                    NativePageTitle(ui.text("设置"))
                    NativeSettingsNavigation(jump)
                    Column(Modifier.fillMaxWidth().padding(top=4.dp)){
                        for((idx,groupId) in SETTINGS_GROUP_IDS.withIndex()){
                            if(idx>0)NativeSeparator()
                            val active=selectedGroup==groupId
                            val interaction=remember{MutableInteractionSource()}
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min=48.dp)
                                    .testTag("settings-group-tab-$groupId")
                                    .clickable(role=Role.Tab,interactionSource=interaction,indication=null){
                                        if(!active){
                                            NativeTactileAudio.tick(context,1160f)
                                            jump.clear()
                                            selectedGroup=groupId
                                        }
                                    }
                                    .nativePressMotion(interaction)
                                    .semantics{selected=active}
                                    .drawBehind{
                                        if(active){
                                            drawRect(colors.surfaceVariant.copy(alpha=0.58f))
                                            drawRect(colors.primary,Offset.Zero,Size(3.dp.toPx(),size.height))
                                        }
                                    }
                                    .padding(horizontal=12.dp,vertical=10.dp),
                                verticalAlignment=Alignment.CenterVertically,
                            ){
                                Text(
                                    ui.text(SettingsCatalog.group(groupId).title),
                                    modifier=Modifier.weight(1f),
                                    style=MaterialTheme.typography.bodyLarge,
                                    color=if(active)colors.primary else colors.onSurface,
                                    maxLines=1,
                                    overflow=TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                Box(Modifier.fillMaxHeight().width(1.dp).background(colors.outlineVariant))
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(detailScroll)
                        .padding(top=6.dp,bottom=36.dp),
                    horizontalAlignment=Alignment.Start,
                ){
                    Column(Modifier.widthIn(max=640.dp).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        if(s.preferencesReadFailed)Text(ui.text("本地设置读取失败，原文件已保留。"),color=MaterialTheme.colorScheme.error)
                        s.message?.takeIf{it.contains("[ERR-STO-PREF]")||it.contains("[ERR-STO-ENOSPC]")||it.contains("[ERR-STO-OOM]")}?.let{
                            Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
                        }
                        renderGroup(selectedGroup)
                    }
                }
            }
        }
    }else{
        NativePageScroll{
            NativePageTitle(ui.text("设置"))
            NativeSettingsNavigation(jump)
            if(s.preferencesReadFailed)Text(ui.text("本地设置读取失败，原文件已保留。"),color=MaterialTheme.colorScheme.error)
            s.message?.takeIf{it.contains("[ERR-STO-PREF]")||it.contains("[ERR-STO-ENOSPC]")||it.contains("[ERR-STO-OOM]")}?.let{
                Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
            }
            for(groupId in SETTINGS_GROUP_IDS)renderGroup(groupId)
        }
    }
    }
}

@Composable internal fun NativeSettingsOptionTitle(title:String,enabled:Boolean=true,actions:@Composable RowScope.()->Unit={}){
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).padding(bottom=4.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(NativeSettingActionGap)){
        val ink=if(enabled)LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.50f)
        Text(title,Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge,color=ink)
        actions()
    }
}

@Composable private fun WorldSettingProgress(){
    val ui=LocalNativeUi.current
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp),
        modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite}){
        NativeBusy(Modifier.size(18.dp))
        Text(ui.text("正在建造世界"),style=MaterialTheme.typography.bodySmall)
    }
}

@Composable fun NativeSettingGroup(key:String,description:String?=null,trailing:(@Composable ()->Unit)?=null,showTrailingWhenCollapsed:Boolean=false,content:@Composable ColumnScope.()->Unit){
    var expanded by rememberNativePageState("settings/disclosure/$key"){false}
    val jump=LocalSettingsJump.current
    LaunchedEffect(jump?.serial){if(jump?.opens(key)==true)expanded=true}
    NativeSettingAnchor(key){
        NativeDisclosure(LocalNativeUi.current.text(key),description,expanded,{expanded=it},
            contentSpacing=0.dp,trailing=trailing,showTrailing=expanded||showTrailingWhenCollapsed,
            contentBottomSpacing=NativeOptionSpacing,content=content)
    }
}

@Composable internal fun NativeSettingSlider(key:String,value:Int,min:Int,max:Int,enabled:Boolean,saving:Boolean=false,error:String?=null,collapsible:Boolean=true,onCommit:(Int)->Unit){
    val ui=LocalNativeUi.current;var open by rememberNativePageState("settings/slider/$key"){false};var preview by remember{mutableStateOf<Int?>(null)}
    var held by remember(key){mutableStateOf<Int?>(null)};var flight by remember(key){mutableStateOf<Int?>(null)};var savingSeen by remember(key){mutableStateOf(false)}
    LaunchedEffect(value,saving,error){
        if(held!=null){if(saving)savingSeen=true;if(value==held||savingSeen&&!saving||error!=null){held=null;savingSeen=false}}
    }
    val jump=LocalSettingsJump.current
    LaunchedEffect(jump?.serial){if(jump?.opens(key)==true)open=true}
    val shown=preview?:held?:flight?:value
    val label=ui.text(key)
    val percentage=if(preview==null)"$shown%"else ui.text("预计 {0}%",shown)
    val slider:@Composable ()->Unit={
        NativePhysicalSlider(label,held?:value,min,max,enabled=enabled||held!=null,onPreview={preview=it},
            onFlightValue={flight=it},onCommit={held=it;savingSeen=false;onCommit(it)})
    }
    NativeSettingAnchor(key){
        if(collapsible)NativeDisclosure(label,null,open,{open=it},valueLabel=percentage,rowHeight=60.dp,contentBottomSpacing=NativeOptionSpacing){slider()}
        else Column(Modifier.fillMaxWidth().padding(vertical=8.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                NativeText(label,NativeTextRole.BODY,Modifier.weight(1f))
                NativeText(percentage,NativeTextRole.BODY)
            }
            slider()
        }
    }
}

@Composable private fun NativeBackups(s:WorkspaceUiState,runtime:WorkspaceActions,onImport:()->Unit,onExport:()->Unit){
    val ui=LocalNativeUi.current;var selected by rememberNativePageState<String?>("settings/backup/selected"){null}
    val restore=rememberNativeRequest(s){selected=null}
    val refresh=rememberNativeRequest(s)
    NativeSettingGroup("本地备份",trailing={
        NativeIconAction(ui.text("刷新"),"reset",{refresh.submit(runtime::refreshBackups)},enabled=!refresh.busy&&!s.busy,pending=refresh.busy)
    }){
        val active=LocalNativePageActive.current
        var attempted by remember(s.generation,s.roomContext){mutableStateOf(false)}
        LaunchedEffect(active,s.backupListingReady,attempted){
            if(s.backupListingReady)attempted=false
            else if(active&&!attempted){attempted=true;refresh.submit(runtime::refreshBackups)}
        }
        NativeRequestError(refresh,"备份暂不可用，请重试。")
        NativeSettingGroup("导入与导出"){
            NativeInlineAction(ui.text("导出 JSON"),onExport,"export",ui.text("导出"),
                enabled=!s.busy,pending=s.backupOperation==BackupOperation.EXPORT)
            NativeSeparator()
            NativeInlineAction(ui.text("导入备份"),onImport,"import",ui.text("选择文件"),
                enabled=!s.busy,pending=s.backupOperation==BackupOperation.READ_IMPORT)
            s.message?.takeIf{
                !it.contains("[ERR-")||it.contains("[ERR-STO-BK-")||it.contains("[ERR-STO-ENOSPC]")||it.contains("[ERR-STO-OOM]")
            }?.let{feedback->
                val isSuccess=!feedback.contains("[ERR-")
                Text(
                    feedback,
                    color=if(isSuccess)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    style=MaterialTheme.typography.bodySmall,
                    modifier=Modifier.padding(top=6.dp).semantics{liveRegion=LiveRegionMode.Polite},
                )
            }
        }
        NativeSeparator()
        for((kind,label) in listOf("operation" to "操作回滚","daily" to "每日合并备份")){
            if(kind=="daily")NativeSeparator()
            NativeSettingGroup(label,trailing=if(kind=="daily") ({
                NativeInfoAction(ui.text("每日合并备份"),ui.text("每日合并为一份，上限 200 MiB；操作回滚另存。"))
            }) else null,showTrailingWhenCollapsed=kind=="daily"){
                if(kind=="daily"){
                    if(s.dailyBackupFailed)Text(ui.text("每日留档未完成，稍后重试。"),color=MaterialTheme.colorScheme.error)
                }
                val roots=s.roots.filter{if(kind=="daily")it.kind=="daily" else it.kind!="daily"}
                if(!s.backupListingReady){if(refresh.busy)Text(ui.text("处理中"),style=MaterialTheme.typography.bodySmall)}
                else if(roots.isEmpty())Text(ui.text("暂无可恢复备份"),style=MaterialTheme.typography.bodySmall)
                if(s.backupListingReady)for(root in roots){
                    NativeInlineAction(root.date?:root.id,{selected=root.id},"import",ui.text("恢复"),enabled=!s.busy)
                }
            }
        }
    }
    NativeSheet(selected,{ui.text("确认恢复")},{selected=null},!restore.busy){id->
        NativeSheetCallout(ui.text("恢复将替换当前记录，并保留操作回滚点。旧计划不会自动续轮。"),icon="import",danger=true)
        NativeAction(ui.text("确认恢复"),{restore.submit{runtime.restore(id,it)}},Modifier.fillMaxWidth(),pending=restore.busy,enabled=!s.busy,danger=true)
        NativeRequestError(restore.error?.let{if(it=="SAVE_FAILED")"RESTORE_FAILED" else it})
    }
}
