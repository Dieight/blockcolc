package com.blockcolc.preview.world

import com.blockcolc.preview.BuildConfig
import com.blockcolc.preview.NativeStartupTrace
import com.blockcolc.preview.StartupTraceOutput
import org.junit.Rule
import org.junit.rules.TestRule
import org.junit.runners.model.Statement
import java.util.logging.Logger

/** Keep real monotonic timings and nested diagnostic spans on a JVM with
 * no android.os.SystemClock/Trace or logcat. Never packaged in an APK. */
abstract class HostWorldTraceTest {
    private object HostOutput:StartupTraceOutput {
        private val sections=ThreadLocal.withInitial{ArrayDeque<String>()}
        private val logger=Logger.getLogger("BlockcolcStartup")
        override fun nanos()=System.nanoTime()
        override fun begin(section:String){checkNotNull(sections.get()).addLast(section)}
        override fun end(){checkNotNull(sections.get()).removeLast()}
        override fun info(message:String){logger.fine(message)}
    }
    @get:Rule val diagnosticTrace=TestRule{test,_->
        if(!BuildConfig.NATIVE_DIAGNOSTICS)test else object:Statement(){
            override fun evaluate(){synchronized(HostOutput){
                val device=NativeStartupTrace.output
                NativeStartupTrace.output=HostOutput
                try{test.evaluate()}finally{NativeStartupTrace.output=device}
            }}
        }
    }
}
