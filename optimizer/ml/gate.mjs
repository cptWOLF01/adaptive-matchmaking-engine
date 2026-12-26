import {parse,compare} from '../policy.mjs';
import {readFileSync} from 'node:fs';
const request=JSON.parse(readFileSync(0,'utf8'));
const baseline=parse(request.base,request.seeds);
const candidate=parse(request.trial,request.seeds);
console.log(JSON.stringify({baseline,candidate,comparison:compare(baseline,candidate)}));
