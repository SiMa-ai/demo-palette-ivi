// Run with node tests/test_companion.js; validate the production WAV encoder.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const source = fs.readFileSync(path.join(__dirname, '../neatride_service/web/app.js'), 'utf8');
const encoder = source.slice(source.indexOf('function pcmWav('), source.indexOf('async function normalizeRecording('));
(async () => {
  const pcmWav = vm.runInNewContext(encoder + '\npcmWav', {Blob});
  const blob = pcmWav(new Float32Array([-2, -1, 0, 1, 2]), 16000);
  const data = Buffer.from(await blob.arrayBuffer());
  assert.equal(blob.type, 'audio/wav');
  assert.equal(data.toString('ascii', 0, 4), 'RIFF');
  assert.equal(data.toString('ascii', 8, 12), 'WAVE');
  assert.equal(data.readUInt16LE(22), 1);
  assert.equal(data.readUInt32LE(24), 16000);
  assert.equal(data.readUInt32LE(40), 10);
  assert.deepEqual(Array.from({length:5}, (_,i)=>data.readInt16LE(44+i*2)), [-32768,-32768,0,32767,32767]);
  const formatter = source.slice(source.indexOf('function displayReply('), source.indexOf('function showQuestion('));
  const displayReply = vm.runInNewContext(formatter + '\ndisplayReply');
  assert.equal(displayReply('{"reply":"A clear response"}'), 'A clear response');
  assert.equal(displayReply('{"command":"navigate home"}'), 'Command: navigate home');
  assert.equal(displayReply('plain text'), 'plain text');
  assert.equal(displayReply('{"reply":'), '{"reply":');
  assert.equal(displayReply('null'), 'null');
  assert.equal(displayReply('{"reply": "A chair'), 'A chair');
  const nodes = Object.fromEntries(['answer','timingFirst','timingTtft','timingTps','timingTotal','metrics'].map(id=>[id,{textContent:''}]));
  const showTimings = vm.runInNewContext(formatter + '\nshowTimings', {$:id=>nodes[id]});
  showTimings({first_response_ms:830,ttft:0.75,tps:21.5,total_ms:1200});
  assert.equal(nodes.timingFirst.textContent,'0.83 s');
  assert.equal(nodes.timingTtft.textContent,'0.75 s');
  assert.equal(nodes.timingTps.textContent,'21.5');
  assert.equal(nodes.timingTotal.textContent,'1.20 s');
  showTimings({});
  assert.equal(nodes.timingTps.textContent,'—');
  const events = [{type:'frame_selected', frame:{frame_id:'slow'}},
    {type:'response_delta', text:'{"reply": "A chair'},
    {type:'response_delta', text:'"}'}];
  let reads = 0;
  const consumeSource = source.slice(source.indexOf('async function consume('), source.indexOf('async function submit('));
  const consume = vm.runInNewContext(consumeSource + '\nconsume', {
    TextDecoder, requestId:null, displayReply, showTimings,
    $: id => nodes[id], showError: error => {throw error;},
    showFrame: () => new Promise(() => {}), // Deliberately never finishes.
  });
  const response = {headers: {get: () => 'test'}, body: {getReader: () => ({
    read: async () => reads++ ? {done:true} : {done:false, value:new TextEncoder().encode(
      events.map(event=>'data: ' + JSON.stringify(event) + '\n\n').join(''))},
    cancel: async () => {},
  })}};
  await consume(response);
  assert.equal(nodes.answer.textContent, 'A chair');
  console.log('Companion WAV encoder, partial replies, and nonblocking thumbnail stream passed.');
})().catch(error=>{console.error(error);process.exitCode=1;});
