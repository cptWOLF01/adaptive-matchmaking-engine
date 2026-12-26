import {sendLoad} from './fixed-rate.mjs';
import {affinity} from './phase13-affinity.mjs';
affinity('issuer');
process.on('message',async args=>{
  try {process.send(await sendLoad(args));}
  catch(e){process.send({failure:e.message});}
});
process.on('disconnect',()=>process.exit(0));
process.send('ready');
