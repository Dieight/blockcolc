import { fail,sha,canonical,sharing,accountDate } from './wire.mjs';

const DAY=86400000;

export class FriendsStore {
  constructor(store){this.store=store;this.db=store.db;}
  pair(a,b){return [a,b].sort();}
  invite(s,code){fail(this.store.account(s.user).friendsEnabled,'FRIENDS_DISABLED',409);fail(typeof code==='string'&&/^[A-F0-9]{18}$/.test(code));
    const other=this.db.prepare('SELECT id,friends_enabled FROM accounts WHERE code=?').get(code);fail(other&&other.friends_enabled&&other.id!==s.user,'FRIEND_NOT_FOUND',404);
    const [a,b]=this.pair(s.user,other.id);const previous=this.db.prepare('SELECT * FROM friends WHERE a=? AND b=?').get(a,b);
    fail(!previous,'INVITE_ALREADY_EXISTS',409);
    // Public external sources have no person or login session to accept an
    // invitation. The reader explicitly adds this read-only source instead.
    const external=this.db.prepare('SELECT 1 FROM external_sources WHERE user=? AND enabled=1').get(other.id);
    this.db.prepare('INSERT INTO friends VALUES(?,?,?,?)').run(a,b,external?'accepted':'pending',s.user);return {sent:true};}
  relation(s,id,action){fail(typeof id==='string'&&id.length>0&&id.length<=128);const [a,b]=this.pair(s.user,id),row=this.db.prepare('SELECT * FROM friends WHERE a=? AND b=?').get(a,b);fail(row,'FRIEND_NOT_FOUND',404);
    if(action==='accept'){fail(row.status==='pending'&&row.sender!==s.user&&this.store.account(s.user).friendsEnabled);this.db.prepare("UPDATE friends SET status='accepted' WHERE a=? AND b=?").run(a,b);}
    else if(action==='remove'){this.store.transaction(()=>{this.db.prepare('DELETE FROM friends WHERE a=? AND b=?').run(a,b);this.db.prepare('DELETE FROM friend_sharing WHERE (user=? AND friend=?) OR (user=? AND friend=?)').run(a,b,b,a);this.store.villages.revoke(a,b);});}
    else fail(false);return {ok:true};}
  friendPolicy(s,id,value){fail(typeof id==='string'&&id.length>0&&id.length<=128);const [a,b]=this.pair(s.user,id);fail(this.db.prepare("SELECT 1 FROM friends WHERE a=? AND b=? AND status='accepted'").get(a,b),'FRIEND_NOT_FOUND',404);
    fail(!this.db.prepare('SELECT 1 FROM external_sources WHERE user=?').get(id),'READ_ONLY_FRIEND',409);
    if(value===null)this.db.prepare('DELETE FROM friend_sharing WHERE user=? AND friend=?').run(s.user,id);
    else this.db.prepare('INSERT INTO friend_sharing VALUES(?,?,?) ON CONFLICT(user,friend) DO UPDATE SET value=excluded.value').run(s.user,id,canonical(sharing(value)));return {ok:true};}
  presence(s,value,execution){this.store.assertSession(s);const h=this.store.head(s.user);fail(h.owner===s.device&&h.execution===execution,'EXECUTION_CHANGED',409);
    if(this.store.integrations.externalBusy(s.user)){
      fail(value?.currentName==null,'EXTERNAL_FOCUS_IN_PROGRESS',409);
      return {ok:true};
    }
    fail(value&&typeof value==='object'&&Object.keys(value).sort().join()==='currentName,estimatedElapsedMs,estimatedEndsAt,startedAt,todayActualFocusMs');
    const now=this.store.clock();fail(Number.isSafeInteger(value.todayActualFocusMs)&&value.todayActualFocusMs>=0&&value.todayActualFocusMs<=DAY);
    const timed=value.estimatedEndsAt!==null;
    if(value.currentName!=null){fail(typeof value.currentName==='string'&&value.currentName.length<=512);
      const start=Date.parse(value.startedAt),end=Date.parse(value.estimatedEndsAt);
      fail(typeof value.startedAt==='string'&&Number.isFinite(start)&&start<=now+30000);
      if(timed)fail(typeof value.estimatedEndsAt==='string'&&Number.isFinite(end)&&end>start&&end-start<=DAY);
      fail(Number.isSafeInteger(value.estimatedElapsedMs)&&value.estimatedElapsedMs>=0&&value.estimatedElapsedMs<=(timed?end:now+30000)-start);
    }else fail(value.startedAt===null&&value.estimatedEndsAt===null&&value.estimatedElapsedMs===0);
    const expires=timed?Math.min(now+90000,Date.parse(value.estimatedEndsAt)):now+90000;
    this.db.prepare('INSERT INTO presence VALUES(?,?,?) ON CONFLICT(user) DO UPDATE SET value=excluded.value,expires=excluded.expires').run(s.user,canonical({...value,updatedAt:new Date(now).toISOString()}),expires);
    return {ok:true};}
  liveStatus(user){
    const row=this.db.prepare('SELECT value,expires FROM presence WHERE user=?').get(user);
    const observed=row?{value:JSON.parse(row.value),persistent:false,expires:row.expires}:null;
    const saved=this.store.sync.live(user);
    if(!observed)return saved;
    if(observed.value.externalState)return observed.expires>this.store.clock()?observed:saved??observed;
    // A legacy phone could report idle before it finished uploading the
    // workspace. Rebuilding the projection must not undo that report.
    if(observed.value.currentName==null&&['focus','extension'].includes(saved?.phase)&&
      Date.parse(observed.value.updatedAt)>Date.parse(saved.value.startedAt))return {...observed,persistent:true};
    // A queued legacy heartbeat may arrive after its round was settled.
    if(observed.value.currentName!=null&&Date.parse(observed.value.startedAt)<=Date.parse(saved?.value.closedThrough))return saved;
    if((observed.value.currentName!=null||observed.expires>this.store.clock())&&(saved?.value.updatedAt??'')<=observed.value.updatedAt)return observed;
    return saved??observed;
  }
  dayTotals(user,zone){
    return this.store.sync.dayTotals(user,zone)??this.calculateDayTotals(user,zone);
  }
  calculateDayTotals(user,zone){
    const history=this.db.prepare("SELECT canonical FROM sync_entries WHERE user=? AND key LIKE 'focusHistory/%'").all(user),totals={};
    for(const record of history){const value=JSON.parse(record.canonical).value;let cursor=Date.parse(value.startedAt),end=cursor+value.actualDurationMs;
      while(cursor<end){const day=accountDate(cursor,zone);let next=end;
        if(accountDate(end-1,zone)!==day){let low=cursor+1,high=Math.min(end,cursor+30*3600000);
          while(low<high){const mid=Math.floor((low+high)/2);if(accountDate(mid,zone)===day)low=mid+1;else high=mid;}next=low;}
        totals[day]=(totals[day]??0)+next-cursor;cursor=next;}}
    return totals;
  }
  visibleFriendPolicy(account,viewer){
    const row=this.db.prepare('SELECT value FROM friend_sharing WHERE user=? AND friend=?').get(account.id,viewer);
    return row?JSON.parse(row.value):account.sharing;
  }
  friendDayRows(account){
    return Object.entries(this.dayTotals(account.id,account.timeZone)).sort(([a],[b])=>b.localeCompare(a))
      .map(([date,actualFocusMs])=>({date,actualFocusMs}));
  }
  externalAvailable(source){
    return source.enabled&&!source.error&&source.expires>this.store.clock()&&source.projection!=null;
  }
  friendHistory(s,id){
    fail(typeof id==='string'&&id.length>0&&id.length<=128);
    const [a,b]=this.pair(s.user,id);
    fail(this.store.account(s.user).friendsEnabled&&this.db.prepare("SELECT 1 FROM friends WHERE a=? AND b=? AND status='accepted'").get(a,b),
      'FRIEND_NOT_FOUND',404);
    const account=this.store.account(id);
    const external=this.db.prepare('SELECT * FROM external_sources WHERE user=?').get(id);
    const today=accountDate(this.store.clock(),account.timeZone);
    if(external){
      fail(this.externalAvailable(external),'HISTORY_UNAVAILABLE',503);
      return {days:JSON.parse(external.projection).days,today,complete:false};
    }
    fail(account.friendsEnabled&&this.visibleFriendPolicy(account,s.user).daily,'HISTORY_UNAVAILABLE',403);
    return {days:this.friendDayRows(account),today,complete:true};
  }
  friends(s,{summary=false,village=false}={}){if(!this.store.account(s.user).friendsEnabled)return [];return this.db.prepare('SELECT * FROM friends WHERE a=? OR b=?').all(s.user,s.user).map(row=>{
    const id=row.a===s.user?row.b:row.a,account=this.store.account(id),base={id,name:account.name,status:row.status,incoming:row.sender!==s.user};
    const external=this.db.prepare('SELECT * FROM external_sources WHERE user=?').get(id);
    if(external){
      base.readOnly=true;base.source={kind:external.kind,name:'Mutsumi Focus',origin:external.origin};
      if(row.status!=='accepted')return base;
      if(!this.externalAvailable(external)){base.stale=true;return base;}
      const {days,...live}=JSON.parse(external.projection);
      if(summary){
        const today=accountDate(this.store.clock(),account.timeZone);
        base.historyRevision=sha(canonical([today,days]));
        base.todayActualFocusMs=days.find(day=>day.date===today)?.actualFocusMs??null;
      }
      else base.days=days.slice(0,366);
      return {...base,...live,updatedAt:new Date(external.updated).toISOString()};
    }
    const override=this.db.prepare('SELECT value FROM friend_sharing WHERE user=? AND friend=?').get(s.user,id);base.sharing=override?JSON.parse(override.value):null;
    if(row.status!=='accepted'||!account.friendsEnabled)return base;
    if(village)base.village=this.store.villages.summary(s.user,id);
    const policy=this.visibleFriendPolicy(account,s.user);
    const live=this.liveStatus(id),snapshot=live?.value;
    base.visible=policy;if(policy.time)base.updatedAt=snapshot?.updatedAt??null;
    if(live&&!live.stale&&(live.persistent||live.expires>this.store.clock())){
      if(policy.status){
        base.focusing=snapshot.currentName!=null&&snapshot.externalState!=='rest';
        if(snapshot.sourceName)base.source={kind:'integration',name:snapshot.sourceName};
        if(snapshot.externalState)base.state=snapshot.externalState;
      }
      if(policy.name)base.currentName=snapshot.externalState?snapshot.taskName:snapshot.currentName;
      if(policy.time){base.startedAt=snapshot.startedAt;base.endsAt=snapshot.estimatedEndsAt;
        if(snapshot.estimated)base.estimated=true;
        if(snapshot.statusExpiresAt)base.statusExpiresAt=snapshot.statusExpiresAt;
        if(snapshot.currentName!=null&&snapshot.estimatedEndsAt===null)base.waitingForEnd=true;
      }
    }else if(policy.status||policy.name||policy.time)base.stale=true;
    if(policy.daily){
      if(summary){
        const head=this.store.head(id);
        const today=accountDate(this.store.clock(),account.timeZone);
        base.historyRevision=[head.epoch,this.store.sync.packageHeads(id).focus.revision,account.timeZone,today].join(':');
        base.todayActualFocusMs=this.dayTotals(id,account.timeZone)[today]??0;
      }else base.days=this.friendDayRows(account).slice(0,366);
    }
    return base;
  });}
}
