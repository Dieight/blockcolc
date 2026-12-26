import { createServer as httpServer } from 'node:http';
import { createServer as httpsServer } from 'node:https';
import { readFileSync } from 'node:fs';
import { isIP } from 'node:net';
import { ApiError,fail,hashPattern } from './wire.mjs';
import { submissionBytes } from './blueprint-queue.mjs';
import { isIntegrationApi } from './integrations.mjs';
import { durationPath,readDurationConstruction } from './duration-construction.mjs';

export function createCloudHandler(store,{onError=()=>{},weather=null,sandboxSyncEnabled=true}={}){
  const rate=new Map();let largeReads=0;
  const limit=(key,maximum,window)=>{const now=Date.now();let entry=rate.get(key);if(!entry||entry.until<now){
    if(rate.size>=10000){for(const [id,value]of rate)if(value.until<now)rate.delete(id);fail(rate.size<10000||rate.has(key),'RATE_LIMIT',429);}
    entry={count:0,until:now+window};rate.set(key,entry);}fail(++entry.count<=maximum,'RATE_LIMIT',429);};
  const read=async(req,max=256*1024)=>{
    fail(!req.headers['content-encoding'],'UNSUPPORTED_ENCODING',415);
    const length=Number(req.headers['content-length']);if(Number.isFinite(length))fail(length>=0&&length<=max,'REQUEST_TOO_LARGE',413);
    const chunks=[];let size=0;for await(const chunk of req){size+=chunk.length;if(size>max)throw new ApiError(413,'REQUEST_TOO_LARGE');chunks.push(chunk);}return Buffer.concat(chunks,size);
  };
  const json=async(req,max)=>{const bytes=await read(req,max);let parsed;try{parsed=JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(bytes));}catch{throw new ApiError(400,'INVALID_JSON');}fail(parsed&&typeof parsed==='object'&&!Array.isArray(parsed));return parsed;};
  const handler=async(req,res,clientAddress)=>{
    res.setHeader('Cache-Control','no-store');res.setHeader('X-Content-Type-Options','nosniff');
    res.setHeader('Content-Security-Policy',"default-src 'none'; frame-ancestors 'none'");
    const sendWire=(wire,status,measured)=>{
      // Explicit byte length for clients showing progress. Do not allocate a
      // second body, or use JS UTF-16 code units for a UTF-8 response.
      if(measured)res.setHeader('Content-Length',Buffer.byteLength(wire,'utf8'));
      res.writeHead(status,{'Content-Type':'application/json; charset=utf-8'});res.end(wire);
    };
    const send=(value,status=200)=>sendWire(JSON.stringify(value),status,false);
    let large=false;
    try{
      const url=new URL(req.url,'http://localhost'),path=url.pathname;fail(!url.search,'INVALID_QUERY');
      if(req.method==='GET'&&path==='/healthz'){send({ok:true,protocol:1});return;}
      const peer=clientAddress??req.socket.remoteAddress??'unknown';limit('all:'+peer,360,60000);
      if(req.method==='POST'&&['/v1/register','/v1/login'].includes(path)){
        limit('auth:'+peer,12,600000);const input=await json(req);const value=path==='/v1/register'?await store.register(input):await store.login(input);send(value);return;
      }
      const header=req.headers.authorization;fail(typeof header==='string'&&header.startsWith('Bearer '),'UNAUTHORIZED',401);
      if(isIntegrationApi(path)){
        const secret=header.slice(7);
        if(req.method==='GET'&&path.endsWith('/friends')){
          const token=store.integrations.authenticate(secret,'friends');
          limit('integration:'+token.user,120,60000);
          send(store.integrations.friends(token));return;
        }
        if(req.method==='PUT'&&path.endsWith('/focus')){
          const token=store.integrations.authenticate(secret,'focus');
          limit('integration:'+token.user,120,60000);
          send(store.integrations.report(secret,await json(req,16384)));return;
        }
        throw new ApiError(405,'METHOD_NOT_ALLOWED');
      }
      const session=store.authenticate(header.slice(7),{touch:path!==durationPath&&path!=='/v1/sync/head'&&path!=='/v1/weather/token'&&path!=='/v1/focus/current'&&path!=='/v1/focus/events'});limit('user:'+session.user,240,60000);
      if((path==='/v1/workspace'||path.startsWith('/v1/workspace/')||path==='/v1/backup/restore') &&
          req.headers['x-blockcolc-focus-credits']!=='1' && store.integrations.hasSettledFocus(session.user)){
        throw new ApiError(409,'CLIENT_UPDATE_REQUIRED');
      }
      const settlements=req.headers['x-blockcolc-settlement']==='1';
      const advertiseSandbox=settlements&&req.headers['x-blockcolc-sandbox']==='2';
      const sandbox=advertiseSandbox&&sandboxSyncEnabled;
      const syncOptions={sandbox,advertiseSandbox,sharedFocus:req.headers['x-blockcolc-shared-focus']==='1'};
      const workspaceData=path==='/v1/workspace'||path.startsWith('/v1/workspace/')||
        path==='/v1/sync/pull'||path==='/v1/sync/commit'||path==='/v1/backup/restore';
      const checkReader=()=>{
        if(!settlements && workspaceData && store.villages.usesExtensions(session.user))
          throw new ApiError(409,'CLIENT_UPDATE_REQUIRED');
      };
      checkReader();
      const authorizedJson=async(max)=>{const input=await json(req,max);store.assertSession(session);checkReader();return input;};
      const authorizedRead=async(max)=>{const input=await read(req,max);store.assertSession(session);return input;};
      let result;
      if(path===durationPath){
        fail(req.method==='GET','METHOD_NOT_ALLOWED',405);
        fail(req.url===path && (!req.headers['content-length'] || req.headers['content-length']==='0') &&
          !req.headers['transfer-encoding'],'DURATION_NO_INPUT');
        result=readDurationConstruction(store,session);
      }else if(req.method==='POST'&&path==='/v1/weather/token'){
        // The client should not send any data for a weather credential; in particular, never read a body.
        fail(req.url===path&&(!req.headers['content-length']||req.headers['content-length']==='0')
          &&!req.headers['transfer-encoding']&&!req.headers['content-encoding'],'WEATHER_TOKEN_NO_INPUT');
        fail(weather!=null,'WEATHER_TOKEN_DISABLED',503);
        limit('weather-peer:'+peer,12,60000);limit('weather-user:'+session.user,4,60000);limit('weather-global',120,60000);
        result=weather.issue(session.user);
      }else if(req.method==='GET'&&path==='/v1/account')result=store.account(session.user);
      else if(req.method==='PATCH'&&path==='/v1/account')result=store.updateAccount(session,await authorizedJson());
      else if(req.method==='POST'&&path==='/v1/password'){limit('password:'+session.user,12,600000);await store.changePassword(session,await authorizedJson());result={ok:true};}
      else if(req.method==='POST'&&path==='/v1/logout'){store.logout(session);result={ok:true};}
      else if(req.method==='GET'&&path==='/v1/devices')result={devices:store.devices(session)};
      else if(req.method==='POST'&&path==='/v1/devices/revoke'){store.revokeDevice(session,(await authorizedJson()).id);result={ok:true};}
      else if(req.method==='GET'&&path==='/v1/focus/current')result=store.sharedFocus.current(session);
      else if(req.method==='GET'&&path==='/v1/focus/events'){
        fail(syncOptions.sharedFocus,'SHARED_FOCUS_REQUIRED',409);
        store.sharedFocus.openEventStream(session,req,res);
        return;
      }
      else if(req.method==='POST'&&path==='/v1/focus/enable'){
        fail(syncOptions.sharedFocus,'SHARED_FOCUS_REQUIRED',409);
        result=store.sharedFocus.enable(session,await authorizedJson(4096));
      }
      else if(req.method==='POST'&&path==='/v1/focus/disable'){
        fail(syncOptions.sharedFocus,'SHARED_FOCUS_REQUIRED',409);
        result=store.sharedFocus.disable(session,await authorizedJson(4096));
      }
      else if(req.method==='POST'&&path==='/v1/focus/command')result=store.sharedFocus.command(session,await authorizedJson(65536));
      else if(req.method==='POST'&&path==='/v1/focus/receipts')result=store.sharedFocus.receipts(session,await authorizedJson(16384));
      else if(req.method==='POST'&&path==='/v1/focus/reconcile')result=store.sharedFocus.reconcile(session,await authorizedJson(512*1024));
      else if(req.method==='GET'&&path==='/v1/sync/head')result=store.sync.head(session,syncOptions);
      else if(req.method==='POST'&&path==='/v1/sync/pull')result=store.sync.pull(session,await authorizedJson(4096),syncOptions);
      else if(req.method==='POST'&&path==='/v1/sync/commit'){
        fail(largeReads<2,'SERVER_BUSY',503);largeReads++;large=true;
        result=store.commit(session,await authorizedJson(100*1024*1024),{...syncOptions,protocol2:true});
      }else if(req.method==='GET'&&path==='/v1/workspace')result=store.workspace(session,syncOptions);
      else if(req.method==='POST'&&path==='/v1/workspace/commit'){
        fail(largeReads<2,'SERVER_BUSY',503);largeReads++;large=true;
        result=store.commit(session,await authorizedJson(100*1024*1024),syncOptions);
      }else if(req.method==='POST'&&path==='/v1/workspace/replace'){
        fail(largeReads<2,'SERVER_BUSY',503);largeReads++;large=true;const input=await authorizedJson(100*1024*1024);
        result=store.replace(session,input,syncOptions);
      }else if(req.method==='POST'&&path==='/v1/execution/claim')result=store.claim(session,await authorizedJson());
      else if(req.method==='POST'&&path==='/v1/execution/release')result=store.release(session,await authorizedJson());
      else if(req.method==='POST'&&path==='/v1/execution/focus/start')result=store.integrations.nativeStart(session,await authorizedJson(4096));
      else if(req.method==='POST'&&path==='/v1/execution/focus/cancel')result=store.integrations.nativeCancel(session,await authorizedJson(4096));
      else if(req.method==='GET'&&path==='/v1/integrations/manage')result=store.integrations.manage(session);
      else if(req.method==='PATCH'&&path==='/v1/integrations/manage')result=store.integrations.share(session,await authorizedJson(4096));
      else if(req.method==='POST'&&path==='/v1/integrations/tokens')result=store.integrations.issue(session,await authorizedJson(4096));
      else if(req.method==='DELETE'&&path.startsWith('/v1/integrations/tokens/'))result=store.integrations.revoke(session,path.slice('/v1/integrations/tokens/'.length));
      else if(req.method==='POST'&&path==='/v1/assets/status')result=store.assetStatus(session,(await authorizedJson()).keys);
      else if(path.startsWith('/v1/assets/')){
        const key=path.slice('/v1/assets/'.length);fail(hashPattern.test(key));
        if(req.method==='PUT'){fail(largeReads<2,'SERVER_BUSY',503);largeReads++;large=true;result=store.putAsset(session,key,await authorizedRead(100*1024*1024));}
        else if(req.method==='GET'){sendWire(store.asset(session.user,key),200,true);return;}
        else throw new ApiError(405,'METHOD_NOT_ALLOWED');
      }else if(req.method==='POST'&&path==='/v1/backup/capture')result=store.capture(session.user);
      else if(req.method==='POST'&&path==='/v1/backup/restore')result=store.restore(session,await authorizedJson(),{settlements,...syncOptions});
      else if(req.method==='GET'&&path==='/v1/blueprints/submissions')result=store.submissions.list(session.user);
      else if(req.method==='POST'&&path==='/v1/blueprints/submissions'){
        limit('blueprints:'+session.user,12,3600000);
        limit('blueprints-peer:'+peer,30,3600000);
        fail(largeReads<2,'SERVER_BUSY',503);largeReads++;large=true;
        result=store.submissions.submit(session.user,await authorizedJson(submissionBytes));
      }else if(req.method==='POST'&&path==='/v1/blueprints/withdraw'){
        result=store.submissions.withdraw(session.user,(await authorizedJson(1024)).id);
      }
      else if(req.method==='GET'&&path==='/v1/friends')result={friends:store.friends(session)};
      else if(req.method==='GET'&&path==='/v1/friends/summary')result={friends:store.friends(session,{summary:true,village:true})};
      else if(req.method==='POST'&&path==='/v1/friends/village')result=store.villages.configure(session,await authorizedJson(2048));
      else if(req.method==='GET'&&/^\/v1\/friends\/village\/[a-f0-9-]{36}$/.test(path)){
        limit('visit:'+session.user,30,60000);
        result=store.villages.snapshot(session,path.slice('/v1/friends/village/'.length),syncOptions);
      }
      else if(req.method==='GET'&&/^\/v1\/friends\/history\/[a-f0-9-]{36}$/.test(path))result=store.friendHistory(session,path.slice('/v1/friends/history/'.length));
      else if(req.method==='POST'&&path==='/v1/friends/invite')result=store.invite(session,(await authorizedJson()).code);
      else if(req.method==='POST'&&path==='/v1/friends/respond'){const v=await authorizedJson();result=store.relation(session,v.id,v.action);}
      else if(req.method==='POST'&&path==='/v1/friends/sharing'){const v=await authorizedJson();result=store.friendPolicy(session,v.id,v.sharing);}
      else if(req.method==='POST'&&path==='/v1/presence'){const input=await authorizedJson();result=store.presence(session,input.snapshot,input.execution);}
      else throw new ApiError(404,'NOT_FOUND');
      if(path==='/v1/sync/pull'||path==='/v1/sync/commit'||path==='/v1/workspace/replace')sendWire(JSON.stringify(result),200,true);
      else send(result??{ok:true});
    }catch(error){
      const known=error instanceof ApiError;if(!known)onError(error?.constructor?.name??'Error');
      if(!res.headersSent){if(error?.status===429||error?.status===503)res.setHeader('Retry-After','5');send({error:known?error.code:'REQUEST_FAILED',...(known&&error.details?{details:error.details}:{})},known?error.status:400);}else res.destroy();
    }finally{if(large)largeReads--;}
  };
  return handler;
}

export function createCloudServer(store,{tls,onError,handler=createCloudHandler(store,{onError})}={}){
  const server=tls?httpsServer({key:readFileSync(tls.key),cert:readFileSync(tls.cert),minVersion:'TLSv1.2',requestTimeout:120000,headersTimeout:15000},handler):httpServer({requestTimeout:120000,headersTimeout:15000},handler);
  server.maxHeadersCount=40;server.maxRequestsPerSocket=100;server.keepAliveTimeout=5000;return server;
}

export function forwardedClientAddress(req){
  const remote=req.socket?.remoteAddress;
  if(remote==='127.0.0.1'||remote==='::1'||remote==='::ffff:127.0.0.1'){
    const forwarded=req.headers['x-blockcolc-client-ip'];
    if(typeof forwarded==='string'&&isIP(forwarded))return forwarded;
  }
  return remote;
}
