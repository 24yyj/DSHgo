const {test}=require('node:test');
const assert=require('node:assert/strict');

test('desktop CLI discovery prefers the runtime shipped with the actual executable',async()=>{
 const {resolveDshBin}=await import('./lib/runtime.js');
 const candidate='D:\\DSH With Spaces\\resources\\runtime\\cli\\bin\\dsh.cmd';
 const options={platform:'win32',executable:'D:\\DSH With Spaces\\DSH.exe',local:'C:\\Local',exists:p=>p===candidate};
 assert.equal(resolveDshBin(undefined,options),candidate);
 assert.equal(resolveDshBin('E:\\custom\\dsh.cmd',options),'E:\\custom\\dsh.cmd');
 assert.equal(resolveDshBin(undefined,{...options,exists:()=>false}),'dsh');
});
test('Serve retry backoff is bounded and does not hammer a permission failure every 30 seconds',async()=>{
 const {serveRetryDelay}=await import('./lib/runtime.js');
 assert.equal(serveRetryDelay(1),60000);
 assert.equal(serveRetryDelay(2),120000);
 assert.equal(serveRetryDelay(99),900000);
});

test('direct pairing helpers pick private LAN addresses and keep a stable strong token',async()=>{
 const fs=require('node:fs'),os=require('node:os'),path=require('node:path');
 const {isPrivateIPv4,lanAddresses,loadOrCreateDirectToken,directPairingText}=await import('./lib/runtime.js');
 for(const ip of ['10.0.0.1','172.16.0.1','172.31.255.254','192.168.1.2','100.64.0.1','100.127.255.254'])assert.equal(isPrivateIPv4(ip),true,ip);
 for(const ip of ['8.8.8.8','172.15.0.1','172.32.0.1','192.169.1.1','100.63.255.255','100.128.0.1','127.0.0.1','not-an-ip'])assert.equal(isPrivateIPv4(ip),false,ip);
 const addresses=lanAddresses({
  'Tailscale':[{family:'IPv4',address:'100.100.1.2',internal:false}],
  'Wi-Fi':[{family:'IPv4',address:'192.168.1.5',internal:false},{family:'IPv6',address:'fe80::1',internal:false},{family:'IPv4',address:'169.254.1.2',internal:false}],
  'Ethernet':[{family:'IPv4',address:'10.0.0.8',internal:false},{family:'IPv4',address:'192.168.1.5',internal:false}],
  'Campus':[{family:'IPv4',address:'100.64.0.2',internal:false},{family:'IPv4',address:'8.8.8.8',internal:false}],
  'Loopback':[{family:'IPv4',address:'127.0.0.1',internal:true}],
 });
 assert.deepEqual(addresses,['10.0.0.8','192.168.1.5','100.64.0.2']);
 const dir=fs.mkdtempSync(path.join(os.tmpdir(),'dsh-direct-'));
 try{
  const file=path.join(dir,'direct.json');
  const first=loadOrCreateDirectToken(file);
  assert.match(first,/^[A-Za-z0-9_-]{43}$/);
  assert.equal(loadOrCreateDirectToken(file),first);
  fs.writeFileSync(file,JSON.stringify({token:'short'}));
  const second=loadOrCreateDirectToken(file);
  assert.notEqual(second,first);
  assert.match(second,/^[A-Za-z0-9_-]{43}$/);
  const text=directPairingText({addresses:['192.168.1.5','10.0.0.8'],port:8125,token:second});
  assert.match(text,/http:\/\/192\.168\.1\.5:8125\/\?dsh_direct=/);
  assert.ok(text.includes('dsh_direct='+second));
  assert.match(text,/仅在同一可信局域网/);
  assert.match(text,/请勿发给他人/);
  assert.match(directPairingText({addresses:[],port:8125,token:second}),/未发现私有 IPv4 地址/);
 }finally{fs.rmSync(dir,{recursive:true,force:true});}
});
