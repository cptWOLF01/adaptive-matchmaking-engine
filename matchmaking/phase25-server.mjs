import {configure} from './phase24-security.mjs';
process.env.MM_PHASE25='1';
if((process.argv[2]||'serve')==='serve')configure();
await import('./phase23-server.mjs');
