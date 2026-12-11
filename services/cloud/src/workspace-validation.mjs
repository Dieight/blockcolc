import {createHash} from 'node:crypto';
import {performance} from 'node:perf_hooks';
import {assembleDomain,fail,validateExtra,validatePlanDomain,workspaceLimits} from './wire.mjs';

// The plan is NOT independent of the domain. Include it, all row keys and
// their exact wire strings; only @preferences has no cross-domain validation.
function domainAndPlanDigest(entries){
  const hash=createHash('sha256');
  for(const key of Object.keys(entries).sort()){
    if(key==='@preferences')continue;
    const wire=entries[key];
    if(typeof wire!=='string')return null;
    hash.update(key.length+':'+wire.length+':').update(key,'utf16le').update(wire,'utf16le');
  }
  return hash.digest('hex');
}

// Never cache a domain, blueprint body or user preferences. An evicted/cold
// account, changed file/row, or explicit restore takes the full validation path.
const MAX_ACCOUNTS=64, MAX_FILES=16384, PROOF_MS=60*60*1000;
export class WorkspaceValidation {
  #proofs=new Map(); #files=0;
  constructor(assets,limits=workspaceLimits){this.assets=assets;this.limits=limits;}
  #drop(user){
    const old=this.#proofs.get(user);
    if(old){this.#files-=old.files.size;this.#proofs.delete(user);}
  }
  validate(user,entries,preferencesOnly=false){
    for(const key of ['@preferences','@plan'])if(entries[key]!=null)validateExtra(key,entries[key]);
    const preferenceBytes=Buffer.byteLength(entries['@preferences']??'');
    const old=preferencesOnly&&this.#proofs.get(user);
    let digest;
    if(old&&performance.now()-old.at<PROOF_MS&&(digest=domainAndPlanDigest(entries))===old.digest){
      let clean=true;
      for(const [key,stamp] of old.files){
        if(!this.assets.unchanged(user,key,stamp)){clean=false;break;}
      }
      if(clean){
        fail(old.entryBytes+preferenceBytes<=this.limits.maxEntryBytes&&old.expandedBytes+preferenceBytes<=this.limits.maxExpandedBytes,'WORKSPACE_TOO_LARGE',413);
        return;
      }
    }
    let files=new Map(),entryBytes,expandedBytes;
    const domain=assembleDomain(entries,key=>this.assets.asset(user,key,files===null?undefined:stamp=>{
      if(stamp===null||(!files.has(key)&&files.size>=MAX_FILES)){files=null;return;}
      files.set(key,stamp);
    }),{...this.limits,onSize:(raw,expanded)=>{entryBytes=raw-preferenceBytes;expandedBytes=expanded-preferenceBytes;}});
    validatePlanDomain(entries,domain);
    this.#drop(user);
    if(files===null)return;
    while(this.#proofs.size>=MAX_ACCOUNTS||this.#files+files.size>MAX_FILES)this.#drop(this.#proofs.keys().next().value);
    // The proof describes these exact checked inputs, not a promised next SQL
    // revision. A later transaction rollback can never bless different rows.
    this.#proofs.set(user,{digest:digest??domainAndPlanDigest(entries),files,entryBytes,expandedBytes,at:performance.now()});
    this.#files+=files.size;
  }
}
