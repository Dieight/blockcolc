import { parentPort, workerData } from 'node:worker_threads';
import { CloudStore } from '../../src/store.mjs';

let now = workerData.now;
const store = new CloudStore(workerData.directory,{clock:()=>now});
parentPort.on('message',message=>{
  if (message===null) {
    store.close();
    parentPort.close();
    return;
  }
  now = message.now;
  parentPort.postMessage(store.sharedFocus.command(workerData.device,message.command));
});
parentPort.postMessage('ready');
