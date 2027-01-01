import { readdir, readFile, writeFile } from 'node:fs/promises';
import { createHash } from 'node:crypto';
import path from 'node:path';

const root=path.resolve('dist');
async function walk(dir){return (await Promise.all((await readdir(dir,{withFileTypes:true})).map(async entry=>entry.isDirectory()?walk(path.join(dir,entry.name)):[path.join(dir,entry.name)]))).flat();}
const files=(await walk(root)).filter(file=>!['sw.js','_headers'].includes(path.basename(file))).sort();
const hash=createHash('sha256');
for(const file of files)hash.update(await readFile(file));
const version=hash.digest('hex').slice(0,16),urls=files.map(file=>'/'+path.relative(root,file).split(path.sep).join('/'));
const source=await readFile('scripts/sw-template.js','utf8');
await writeFile(path.join(root,'sw.js'),source.replace('__VERSION__',version).replace('__PRECACHE__',JSON.stringify(urls)));
console.log(`PWA: precaching ${urls.length} versioned app-shell files (${version}). Private API responses are excluded.`);
