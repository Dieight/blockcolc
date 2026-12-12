package com.blockcolc.domain

data class ReportedFocusTime(
    val id:String,
    val elapsedMs:Long,
    val plannedMs:Long,
    val interrupted:Boolean=false,
)

/** Result of attributing sub-round time inside one settled report batch.
 *
 * Policy:
 * - Completed & early-completed rounds keep their own actual duration (never
 *   averaged across earlier rounds, and unallocated short rounds stay
 *   unallocated with their full duration).
 * - Only settled sub-half interrupted extension tails ([ReportedFocusTime.interrupted])
 *   are folded onto the **final** allocated round, and only when every completed
 *   round in the batch has been allocated. */
data class DistributedReportTime(
    val durations:Map<String,Long>,
    val foldedInto:Map<String,String> = emptyMap(),
)

object FocusReportTime {
    /** Orders completed rounds with full nominal rounds first and any short
     * final round(s) last, preserving relative order within each group. */
    fun <T> orderFullFirst(items:List<T>,elapsed:(T)->Long,planned:(T)->Long):List<T>{
        val nominal=items.maxOfOrNull(planned)?:return items
        val full=ArrayList<T>(items.size)
        val short=ArrayList<T>()
        for(item in items){
            if(elapsed(item)>=nominal)full.add(item)else short.add(item)
        }
        return if(short.isEmpty())items else full+short
    }

    fun distributeDetailed(sessions:List<ReportedFocusTime>,recipients:List<String>):DistributedReportTime{
        if(recipients.isEmpty())return DistributedReportTime(emptyMap())
        val completed=sessions.filter{!it.interrupted}
        if(recipients.size<completed.size)return DistributedReportTime(emptyMap())
        val tails=sessions.filter{it.interrupted&&it.elapsedMs>0L}
        if(tails.isEmpty())return DistributedReportTime(emptyMap())
        val byId=completed.associateBy{it.id}
        val orderedRecipients=orderFullFirst(
            recipients.filter{it in byId},
            elapsed={byId.getValue(it).elapsedMs},
            planned={byId.getValue(it).plannedMs},
        )
        val lastId=orderedRecipients.lastOrNull()?:return DistributedReportTime(emptyMap())
        val tailTotal=tails.sumOf{it.elapsedMs}
        if(tailTotal<=0L)return DistributedReportTime(emptyMap())
        val durations=linkedMapOf<String,Long>()
        val foldedInto=linkedMapOf<String,String>()
        for(tail in tails){
            durations[tail.id]=0L
            foldedInto[tail.id]=lastId
        }
        durations[lastId]=byId.getValue(lastId).elapsedMs+tailTotal
        return DistributedReportTime(durations,foldedInto)
    }

    fun distribute(sessions:List<ReportedFocusTime>,recipients:List<String>):Map<String,Long> =
        distributeDetailed(sessions,recipients).durations
}
