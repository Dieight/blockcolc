// Run under the cloud service account on the server. No HTTP admin endpoint.
import { DatabaseSync } from 'node:sqlite';
import { existsSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { BlueprintQueue } from './blueprint-queue.mjs';

const [command,id,arg] = process.argv.slice(2);
const data = process.env.BLOCKCOLC_CLOUD_DATA;
if (!data || !existsSync(join(data,'cloud.db'))) throw new Error('Set BLOCKCOLC_CLOUD_DATA to the existing service data directory');
const db = new DatabaseSync(join(data,'cloud.db'));
try {
  db.exec('PRAGMA busy_timeout=5000; PRAGMA foreign_keys=ON;');
  const queue = new BlueprintQueue(db);
  switch(command) {
    case 'list': console.log(JSON.stringify(queue.pending(),null,2)); break;
    case 'export': {
      const { receipt, blueprint } = queue.readForReview(id);
      if (!arg || !arg.endsWith('.json')) throw new Error('Supply an unused .json path');
      writeFileSync(arg,JSON.stringify(blueprint),{mode:0o600,flag:'wx'});
      console.log(JSON.stringify(receipt));
      break;
    }
    case 'select': console.log(JSON.stringify(queue.decide(id,arg))); break;
    case 'reject': console.log(JSON.stringify(queue.decide(id,null))); break;
    default: throw new Error('list | export ID file.json | select ID vX.Y.Z | reject ID');
  }
} finally { db.close(); }
