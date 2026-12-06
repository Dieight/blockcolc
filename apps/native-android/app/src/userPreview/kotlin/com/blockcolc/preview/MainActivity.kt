package com.blockcolc.preview
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
/** Single user-facing root. Intent extras cannot select experimental renderers. */
class MainActivity:ComponentActivity(){
 @Volatile private var composedStage=0
 private var splashGate:ViewTreeObserver.OnPreDrawListener?=null
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  com.blockcolc.preview.ui.prepareNativeMainWindow(window)
  NativeStartupTrace.point("activity-created")
  val runtime=PreviewRuntime.get(this)
  if(BuildConfig.BUILD_TYPE!="benchmark"){
   val createdAtMs=SystemClock.uptimeMillis()
   val contentView=findViewById<View>(android.R.id.content)
   val gate=object:ViewTreeObserver.OnPreDrawListener{
    override fun onPreDraw():Boolean{
     val elapsed=SystemClock.uptimeMillis()-createdAtMs
     val stage=composedStage
     val release=elapsed>=600L||stage>=2||(stage>=1&&elapsed>=280L)
     if(release){
      if(contentView.viewTreeObserver.isAlive)contentView.viewTreeObserver.removeOnPreDrawListener(this)
      splashGate=null
     }
     return release
    }
   }
   splashGate=gate
   contentView.viewTreeObserver.addOnPreDrawListener(gate)
  }
  // R8 removes this entire branch and its intent keys from user releases.
  // One benchmark APK can compare moving/still artwork with identical code.
  val loading=if(BuildConfig.BUILD_TYPE=="benchmark"){
   val family=intent.getStringExtra("p3LoadingArt")
   val moving=intent.getBooleanExtra("p3LoadingAnimated",true)
   if(family=="house"||family=="tomato"||!moving)com.blockcolc.preview.ui.NativeLoadingChoice(family=="tomato",0,moving)else null
  }else null
  // A benchmark may pin the existing session-only visual controls. User
  // releases remove this branch and ignore the extra; business time is real.
  val debug=if(BuildConfig.BUILD_TYPE=="benchmark"&&intent.getStringExtra("p4VisualPreset")=="clear-afternoon")
   com.blockcolc.world.NativeWorldDebug(true,com.blockcolc.world.NativeDebugWeather.CLEAR,900,0.0)else null
  // Use a new private derived-cache slot for each cold rebuild sample. The
  // usual cache and the authoritative database retain their own identities.
  val cacheTag=if(BuildConfig.BUILD_TYPE=="benchmark")intent.getStringExtra("p4ColdCacheTag")
   ?.takeIf{it.matches(Regex("[a-f0-9]{16}"))} else null
  BlockcolcWidgetRouter.routeFrom(intent)
  setContent{NativeApp(runtime,loading,debug,cacheTag,onStartupStageComposed={composedStage=maxOf(composedStage,it)})};runtime.start()
 }
 override fun onNewIntent(intent:android.content.Intent){super.onNewIntent(intent);setIntent(intent);BlockcolcWidgetRouter.routeFrom(intent)}
 override fun onResume(){super.onResume();PreviewRuntime.get(this).foreground(true)}
 override fun onStop(){PreviewRuntime.get(this).activityStopped(this);super.onStop()}
 override fun onDestroy(){
  splashGate?.let{gate->
   val vto=findViewById<View>(android.R.id.content)?.viewTreeObserver
   if(vto!=null&&vto.isAlive)vto.removeOnPreDrawListener(gate)
   splashGate=null
  }
  super.onDestroy()
 }
}
