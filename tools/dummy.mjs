/* 시험용 더미 서버. 상태를 새 임시 폴더에 두어 다른 시험이나 켜 둔 더미와 섞이지 않는다.
   node tools/dummy.mjs [dummy-api 폴더] [--port 8787]   첫 줄에 포트를 적는다 */
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {pathToFileURL} from 'node:url';

const [dir='../dummy-api']=process.argv.slice(2).filter((a,i,all)=>!a.startsWith('--')&&!all[i-1]?.startsWith('--'));
const at=process.argv.indexOf('--port');
const {startServer}=await import(pathToFileURL(path.resolve(dir,'server.mjs')));
const dataFile=path.join(fs.mkdtempSync(path.join(os.tmpdir(),'ordernow-')),'state.json');
const {port}=await startServer({port:at>0?Number(process.argv[at+1]):0,dataFile,quiet:true});
console.log(port);
process.stdin.on('end',()=>process.exit()).resume();
