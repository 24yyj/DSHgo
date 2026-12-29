import path from 'node:path';
import {existsSync, readFileSync, writeFileSync} from 'node:fs';
import {randomBytes} from 'node:crypto';
import os from 'node:os';

export function resolveDshBin(configured,{executable=process.execPath,resources=process.resourcesPath,local=process.env.LOCALAPPDATA,exists=existsSync,platform=process.platform}={}){
  if(configured)return String(configured);
  const p=platform==='win32'?path.win32:path;
  const roots=[resources,p.join(p.dirname(executable),'resources')];
  if(local)roots.push(p.join(local,'Programs','DeepSeek Harness','resources'),p.join(local,'Programs','DeepSeekHarness','resources'));
  for(const root of roots.filter(Boolean)){
    const file=p.join(root,'runtime','cli','bin',platform==='win32'?'dsh.cmd':'dsh');
    if(exists(file))return file;
  }
  return 'dsh';
}
export function serveRetryDelay(failures){return Math.min(15*60*1000,30000*2**Math.min(failures,5));}

function ipv4Octets(address){
  const parts=String(address||'').split('.');
  if(parts.length!==4||!parts.every(p=>/^[0-9]{1,3}$/.test(p)))return null;
  const octets=parts.map(Number);
  return octets.every(n=>n>=0&&n<=255)?octets:null;
}

export function isPrivateIPv4(address){
  const ip=ipv4Octets(address);
  if(!ip)return false;
  return ip[0]===10
    || (ip[0]===172&&ip[1]>=16&&ip[1]<=31)
    || (ip[0]===192&&ip[1]===168)
    || (ip[0]===100&&ip[1]>=64&&ip[1]<=127);
}

/** RFC1918 LAN addresses first, then CGNAT-style private addresses; tailnet interfaces are excluded. */
export function lanAddresses(interfaces=os.networkInterfaces()){
  const found=new Map();
  for(const [name,list] of Object.entries(interfaces||{})){
    if(/^(tailscale|utun|wg)/i.test(name))continue;
    for(const ni of list||[]){
      const family=ni.family==='IPv4'||ni.family===4;
      if(!family||ni.internal||!isPrivateIPv4(ni.address))continue;
      const ip=ipv4Octets(ni.address);
      const rank=(ip[0]===10||ip[0]===172||ip[0]===192)?0:1;
      const previous=found.get(ni.address);
      if(previous===undefined||rank<previous)found.set(ni.address,rank);
    }
  }
  return [...found.entries()].sort((a,b)=>a[1]-b[1]||a[0].localeCompare(b[0])).map(([address])=>address);
}

/** Keep a stable pairing token across bridge restarts; reject malformed/weak files. */
export function loadOrCreateDirectToken(file,{readFile=readFileSync,writeFile=writeFileSync,random=randomBytes}={}){
  try{
    const saved=JSON.parse(readFile(file,'utf8'));
    const token=String(saved&&saved.token||'');
    if(/^[A-Za-z0-9_-]{32,}$/.test(token))return token;
  }catch{}
  const token=random(32).toString('base64url');
  writeFile(file,JSON.stringify({version:1,token,createdAt:new Date().toISOString()},null,2)+'\n',{encoding:'utf8',mode:0o600});
  return token;
}

export function directPairingText({addresses=[],port,token}){
  const lines=[
    'DSHgo 校园网直连（仅在同一可信局域网/校园网内使用）',
    '',
    '手机端：设置 → 连接方式 → 校园网直连 → 粘贴下面任意一条完整地址',
    '',
  ];
  if(addresses.length){
    for(const address of addresses){
      const host=address.includes(':')?`[${address}]`:address;
      lines.push(`http://${host}:${port}/?dsh_direct=${encodeURIComponent(token)}`);
    }
  }else{
    lines.push('未发现私有 IPv4 地址。请确认电脑已连接校园网，并在手机端手动填写电脑的局域网地址。');
  }
  lines.push(
    '',
    '说明：',
    '1. 电脑和手机需在同一校园网，且校园网未开启客户端隔离；Windows 防火墙需允许 Node.js 在专用/校园网络入站。',
    '2. 配对令牌等同于工作台访问权，请勿发给他人；如泄露，删除 ~/.dsh/phone-remote-direct.json 后重启 dsh 可重新生成。',
    '3. 直连使用局域网 HTTP，仅建议在可信校园网使用；离开校园网请切回 Tailscale 隧道。',
    '4. 修改端口或电脑 IP 变化后，重新打开本文件获取新地址。'
  );
  return lines.join('\n')+'\n';
}
