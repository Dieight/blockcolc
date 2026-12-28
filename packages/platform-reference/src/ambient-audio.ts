import {ReferenceHost,referencePlugin} from './reference-host';
export interface AmbientImport {id:string;name:string;bytes:number;durationMs:number}
interface AmbientAudioPlugin {
  configure(options:{sources:string[];volume:number;rainIntensity?:number}):Promise<void>;
  list():Promise<{items:AmbientImport[]}>;
  importAudio():Promise<{cancelled:boolean;item?:AmbientImport}>;
  remove(options:{id:string}):Promise<void>;
}
export const nativeAmbientAudio=referencePlugin<AmbientAudioPlugin>('AmbientAudio');
export const isNativeAmbient=()=>ReferenceHost.isNativePlatform()&&ReferenceHost.getPlatform()==='android';
