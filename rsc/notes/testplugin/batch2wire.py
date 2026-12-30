# Minimal MC 26.3 client for the isolated offline test server; no external endpoints.
import io,json,re,socket,struct,subprocess,sys,zlib
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent))
from carpet_wire import OMITTED
port=int(sys.argv[1]); name=sys.argv[2]; op=name=='CarpetTester'
game=Path('source/leaves-server/src/minecraft/java/net/minecraft/network/protocol/game/GameProtocols.java').read_text()
ids={}
for side in ['SERVERBOUND','CLIENTBOUND']:
 for i,key in enumerate(re.findall(r'(?:addPacket|withBundlePacket)\(\s*\w+PacketTypes\.('+side+r'_\w+)',game)):ids[key]=i
conn=socket.create_connection(('127.0.0.1',port),timeout=10);raw=conn.makefile('rb');compress=False
def vi(n):return bytes([n]) if n<128 else bytes([n%128+128])+vi(n//128)
def string(s):return vi(len(s.encode()))+s.encode()
def read(f):
 n=0
 for a in range(5):
  b=f.read(1)[0];n|=(b%128)<<(7*a)
  if b<128:return n
 raise ValueError()
def send(i,p=b''):
 b=vi(i)+p
 if compress:b=(vi(len(b))+zlib.compress(b) if len(b)>=threshold else b'\0'+b)
 conn.sendall(vi(len(b))+b)
def recv():
 f=io.BytesIO(raw.read(read(raw)))
 if compress and read(f):f=io.BytesIO(zlib.decompress(f.read()))
 return read(f),f
send(0,vi(777)+string('localhost')+struct.pack('>H',port)+b'\2');send(0,string(name)+bytes(16))
while True:
 i,b=recv()
 if i==3:threshold=read(b);compress=True
 elif i==2:send(3);break
 else:raise ValueError((i,b.read(130)))
brand=None
while True:
 i,b=recv()
 if i==1 and b.read(read(b))==b'minecraft:brand':brand=b.read(read(b)).decode()
 if i==15:send(7,b'\0')
 if i==4:send(4,b.read())
 if i==2:raise ValueError(b.read(200))
 if i==3:send(3);break
def utf(s):return struct.pack('>H',len(s.encode()))+s.encode()
def client_info(locale):
 return string(locale)+bytes([3,0,1,127,1,0,1,0])

def translations(code):
 return json.loads(Path('source/leaves-server/src/main/resources/assets/carpet/lang/'+code+'.json').read_text())

if sys.argv[3] in ('protocol','languagewire','commands','gate','scriptwire','ruleflags'):
 def nbt(d):return b''.join((b'\10'+utf(k)+utf(v) if isinstance(v,str) else b'\12'+utf(k)+nbt(v)) for k,v in d.items())+b'\0'
 def payload(channel,d):send(ids['SERVERBOUND_CUSTOM_PAYLOAD'],string('carpet:'+channel)+b'\12'+nbt(d))
 def packet():
  while True:
   i,b=recv()
   if i==ids['CLIENTBOUND_DISCONNECT']:raise ValueError(b.read(250))
   if i==ids['CLIENTBOUND_KEEP_ALIVE']:send(ids['SERVERBOUND_KEEP_ALIVE'],b.read())
   if i==ids['CLIENTBOUND_CUSTOM_PAYLOAD']:
    c=b.read(read(b))
    if c==b'carpet:hello':return b.read()
 hi=packet();assert b'69' in hi,hi[:100];print('HI',hi)
 if sys.argv[3]=='protocol':
  assert brand=='RedVein' and b'carpet-redvein-26.3-' in hi,(brand,hi[:100])
  print('PASS minecraft:brand and carpet:hello',brand)
 from carpet_wire import read_tag,check_rules
 if sys.argv[3]=='languagewire':send(ids['SERVERBOUND_CLIENT_INFORMATION'],client_info('pt_br'))
 # A request without a completed handshake must never execute.
 payload('hello',{'clientCommand':{'id':'early','command':'/carpet fakePlayerAutoFish true'}})
 payload('hello',{'420':'loopback-test'})
 r=packet()
 snapshot=check_rules(r)
 print(f'PASS {533-len(OMITTED)} Lophine and {370-len(OMITTED)} Leaves manager/rule pairs',len(r),'bytes')
 if sys.argv[3]=='ruleflags':
  assert port != 25565 and name=='CarpetGuest'
  for key in [('carpet','testRule'),('carpetamsaddition','testRule'),('carpet','ctrlQCraftingFix'),('carpet','hopperCounters')]:
   assert snapshot[key]=='true',(key,snapshot[key])
  print('PASS restored native, AMS, legacy alias and shared Leaves rule values')
  sys.exit(0)
 if sys.argv[3]=='gate':
  assert port != 25565 and op
  import time
  setting='leaves config protocol.leaves-carpet-support '
  def toggle(value):
   send(ids['SERVERBOUND_CHAT_COMMAND'],string(setting+value))
   target='leaves-carpet-support: '+value
   end=time.time()+4
   while time.time()<end and target not in Path('.verify/redvein.yml').read_text():
    time.sleep(0.05)
   assert target in Path('.verify/redvein.yml').read_text(),target
  toggle('false')
  payload('hello',{'420':'disabled'})
  payload('rule',{'Rule':'fakePlayerAutoFish','Value':'true'})
  toggle('true')
  assert set(read_tag(packet()))=={'69'}
  payload('rule',{'Rule':'fakePlayerAutoFish','Value':'true'})
  payload('hello',{'420':'fresh'})
  assert check_rules(packet())==snapshot
  send(ids['SERVERBOUND_CHAT_COMMAND'],string('leaves config protocol.pca.pca-sync-player-entity nobody'))
  updated=check_rules(packet())
  assert updated['pca','pcaSyncPlayerEntity']=='nobody'
  send(ids['SERVERBOUND_CHAT_COMMAND'],string('leaves config protocol.pca.pca-sync-player-entity '+snapshot['pca','pcaSyncPlayerEntity']))
  assert check_rules(packet())==snapshot
  print('PASS gate disable, disabled edits ignored, fresh handshake and PCA config resync')
  sys.exit(0)
 if sys.argv[3] in ('commands','scriptwire'):
  assert port != 25565 and name in ('CarpetTester','CarpetGuest')
  payload('hello',{'420':'second-handshake'})
  assert check_rules(packet())==snapshot
  def request(cmd,keys=(),request_id='cmd'):
   payload('hello',{'clientCommand':{'id':request_id,'command':cmd}})
   changes=check_rules(packet(),*keys) if keys else {}
   result=read_tag(packet())['clientCommand']
   assert result['id']==request_id,(cmd,result)
   assert len(result.get('output',[]))<=12 and all(len(line)<=512 for line in result.get('output',[]))
   print('command',cmd[:64],str(result)[:152])
   return changes,result
  if sys.argv[3]=='scriptwire':
   if op:
    for case,expr in enumerate(['39+3','plugin_leavesselftest__next_tick()', "if(query(player(),'name')=='CarpetTester',42,0)"]):
     _,res=request('script run '+expr,request_id=f'sc-{case}')
     assert res['return']==42 and any('42' in t for t in res['output']),res
    _,res=request('execute as @s run script run 6*7')
    assert res['return']==42,res
    print('PASS Scarpet command feedback, plugin next tick, sender identity and execute redirection')
   else:
    _,res=request('script run 40+2')
    assert res['return']==0 and not any('= 42' in t for t in res.get('output',[])),res
    print('PASS guest protocol command cannot run an expression')
   sys.exit(0)
  payload('hello',{'clientCommand':{'id':'x'*1025,'command':'carpet fakePlayerAutoFish true'}})
  payload('hello',{'clientCommand':{'id':'ignored','command':'a'*16385}})
  _,res=request('rsc_test_cancel')
  assert res.get('return')==0 and not res.get('output')
  _,res=request('rsc_test_redirect')
  if not op:
   for command in ('carpet fakePlayerAutoFish true','/carpet:carpet fakePlayerAutoFish true',
                   'carpet setDefault testRule true', 'carpet ctrlQCraftingFix true'):
    _,res=request(command)
    assert 'Missing permission' in res.get('error','')
   _,res=request('time set 9000')
   assert res['return']==0
   _,res=request('/help')
   assert not res.get('error')
   print('PASS blocked guest edits and normal guest command dispatch')
   sys.exit(0)
  assert res['return']>0 and any('time' in t.lower() for t in res.get('output',[])),res
  _,res=request('/time query gametime',request_id='T'*1024)
  assert res['return']>=1 and len(res.get('output',[]))>=1
  # Temporary values, save of an unchanged active value, rollback and the legacy API.
  assert snapshot['carpet','fakePlayerAutoFish']=='false'
  for key in ['fakePlayerAutoFish','movableAmethyst','ctrlQCraftingFix','testRule']:
   init=snapshot['carpet',key]
   flip='true' if init=='false' else 'false'
   def value(cmd,desired):
    changed,res=request('carpet '+cmd,(key,))
    assert set(changed.values())=={desired} and res['return']==1
   def stored(desired):
    _,res=request('carpet '+key)
    assert any(('saved: '+desired) in line.lower() for line in res.get('output',[])),res
   changed,res=request('/carpet:carpet '+key+' '+flip,(key,))
   assert set(changed.values())=={flip} and res['return']==1
   stored(init)
   value(key+' '+init,init)
   value(key+' '+flip,flip);stored(init)
   _,res=request('carpet setDefault '+key+' '+flip)
   assert res['return']==1;stored(flip)
   value('setDefault '+key+' '+init,init);stored(init)
  print('PASS Ctrl+Q and AMS test flag, temporary and persistent edits, aliases and saved values')
  _,res=request('carpet superSecretSetting true')
  assert res['return']==1
  _,res=request('carpet fakePlayerAutoFish true')
  assert res['return']==1
  payload('hello',{'clientCommand':{'id':'resume','command':'carpet superSecretSetting false'}})
  resumed=check_rules(packet())
  assert resumed['carpet','fakePlayerAutoFish']=='true'
  assert read_tag(packet())['clientCommand']['id']=='resume'
  _,res=request('carpet fakePlayerAutoFish false',('fakePlayerAutoFish',))
  assert res['return']==1
  _,res=request('carpet list')
  assert res['return']==495-len(OMITTED) and len(res.get('output',[]))==12
  if OMITTED:
   for key in sorted(OMITTED):
    _,res=request('carpet '+key)
    assert res['return']==0,(key,res)
   payload('rule',{'Rule':'noToolBreak','Value':'true'})
   _,res=request('carpet noToolBreak')
   assert res['return']==0,res
   print('PASS hidden Org rules rejected via commands and legacy edits')
  print('PASS handshake, lengths, ordinary commands, event cancellation and rewrite, temp/shared/durable settings, secret resync')
  sys.exit(0)
 if sys.argv[3]=='languagewire':
  # A second client connects while the first is still using fr_ca. Only the mod-facing value is resolved.
  assert name=='UpdateTester' and port!=25565
  def language_rule(data,code,count):
   assert data.count(utf('Rule'))==count and utf('Rule')+utf('language') in data and utf('Value')+utf(code) in data,(code,data[:200])
   assert utf('Value')+utf('auto') not in data
   payload('hello',{'clientCommand':{'id':'locale','command':'/carpet language'}})
   result=packet();assert b'language = auto' in result and translations(code)['rule.language.desc'].encode() in result,result[:340]
   print('language wire',count,code)
  language_rule(r,'pt_br',len(snapshot))
  for locale,code in [('es_mx','es_ar'),('zh_hk','zh_tw'),('ja_jp','en_us')]:
   send(ids['SERVERBOUND_CLIENT_INFORMATION'],client_info(locale));language_rule(packet(),code,1)
  # A fixed value supersedes the current client locale, then auto resolves it again.
  for mode,code in [('zh_cn','zh_cn'),('auto','en_us')]:
   payload('rule',{'Rule':'language','Value':mode});delta=packet()
   assert utf('Rule')+utf('language') in delta and utf('Value')+utf(code) in delta and delta.count(utf('Rule'))==1,delta
   result=packet();assert utf('return')+struct.pack('>i',1) in result and ('language = '+mode).encode() in result,result
  print('PASS per-client full and incremental language sync, localized protocol replies and strict wire codes')
  sys.exit(0)
 assert port!=25565
 new_rules='netherWaterPlacement creativeNetherWaterPlacement disableRespawnBlocksExplode xpTrackingDistance disableFurnaceDropExperience powerfulExpMending immuneShulkerBullet shulkerHitLevitationDisabled mitePearl notDamageEnderPearl disableOpenOrWaterDetection forceOpenContainer creativeOpenContainerForcibly creativeShulkerBoxDropsDisabled hopperSuctionDisabled dispenserNoItemCost dropperNoItemCost infiniteTrades villagerInfiniteTrade easyRefreshTrades quickVillagerLevelUp disableBatCanSpawn peacefulCreeper superChargedCreeper leaderZombieSpawnWithMaxHealthDisabled blueSkullController undyingCoral easyCompost extinguishedCampfire easyMineDragonEgg safePointedDripstone explosionNoEntityInfluence wetExplosionReintroduced disableWindChargeEffect itemAntiExplosion itemEntitySkipMovementDisabled'.split()
 assert len(new_rules)==36 and all((utf('Rule')+utf(key) in r)==(key not in OMITTED) for key in new_rules)
 for key,value,default in [('forceOpenContainer','shulker_box','false'),('xpTrackingDistance','12.5','8.0'),('mitePearl','true','false'),('blueSkullController','never','vanilla'),('itemAntiExplosion','no_blast_wave','false'),('easyCompost','true','false')]:
  for setting in ([value,default] if op else [value]):
   payload('rule',{'Rule':key,'Value':setting})
   delta=packet()
   if op:
    assert set(check_rules(delta,key).values())=={setting},delta[:200]
    assert utf('return')+struct.pack('>i',1) in packet()
   else:assert b'Missing permission' in delta and b'clientCommand' in delta,delta
 if op:
  for k,v in [('forceOpenContainer','true'),('xpTrackingDistance','-1'),('xpTrackingDistance','128.5'),('xpTrackingDistance','NaN'),('itemAntiExplosion','all'),('blueSkullController','always')]:
   payload('rule',{'Rule':k,'Value':v})
   reply=packet()
   assert utf('return')+struct.pack('>i',0) in reply and utf('Rules') not in reply,reply
 print('PASS 36 recent rules on wire, permissions and typed updates',name)
 fake=sorted(re.findall(r'^\| `(fakePlayer\w+)`',Path('notes/Carpet规则索引.md').read_text(),re.M))
 assert len(fake)==24 and all((utf('Rule')+utf(k) in r)==(k not in OMITTED) for k in fake)
 fake=[k for k in fake if k not in OMITTED]
 print('PASS fakePlayer* full sync',len(fake),'including fakePlayerAutoFish and fakePlayerAutoReplenishmentFormShulkerBox')
 for n,(channel,expected) in enumerate([('rule','true'),('hello','false')]):
  payload(channel,{'Rule':'fakePlayerAutoFish','Value':expected} if not n else {'clientCommand':{'id':'test','command':'/carpet setDefault fakePlayerAutoFish '+expected}})
  r=packet();print('recv',r[:200]);
  if op:
   assert set(check_rules(r,'fakePlayerAutoFish').values())=={expected}
   r=packet();print('result',r[:200]);assert utf('return')+struct.pack('>i',1) in r
  else:assert b'Missing permission' in r and b'clientCommand' in r
 print('PASS',name)
 sys.exit(0)
import time
while True:
 i,b=recv()
 if i==ids['CLIENTBOUND_PLAYER_POSITION']:
  tid=read(b); xyz=b.read(24);b.read(24); rot=b.read(8);time.sleep(.12);send(ids['SERVERBOUND_ACCEPT_TELEPORTATION'],vi(tid)+xyz+rot);send(ids['SERVERBOUND_PLAYER_LOADED']);break
 if i==ids['CLIENTBOUND_DISCONNECT']:raise ValueError(b.read(250))

def chat(command,until,*expect,components=None):
 time.sleep(.15);send(ids['SERVERBOUND_CHAT_COMMAND'],string(command)); r=b''; messages=[];deadline=time.time()+6
 while time.time()<deadline:
  i,b=recv()
  if i==ids['CLIENTBOUND_DISCONNECT']:raise ValueError(b.read(250))
  if i==ids['CLIENTBOUND_KEEP_ALIVE']:send(ids['SERVERBOUND_KEEP_ALIVE'],b.read())
  if i!=ids['CLIENTBOUND_SYSTEM_CHAT']:continue
  m=b.read();r+=m;messages.append(m)
  if until.encode() in m:break
 else:raise ValueError((command,r[-650:]))
 if components is not None:
  from carpet_wire import read_tag
  assert messages[-1][-1]==0, 'unexpected overlay'
  components.append(read_tag(messages[-1][:-1]))
 print(command,'->',len(messages),'chat lines,',len(r),'bytes')
 for e in expect:
  assert e.encode() in r,(command,e,r[:420])
 for m in messages:
  words=[s.decode('utf8','replace') for s in re.findall(b'\x08\x00\x04text..([^\x00-\x1f]+)',m)]
  if words: print(' ',''.join(words)[:240])
 return r
def button(component, label):
 children=component.get('extra',[]) if isinstance(component,dict) else component
 assert isinstance(children,list),component
 matches=[part for part in children if isinstance(part,dict) and part.get('text')=='['+label+']']
 assert len(matches)==1,(label,component)
 target=matches[0]
 assert target['click_event']['action']=='run_command' and target['hover_event']['action']=='show_text',target
 return target['click_event']['command']

def change_offer(key, value, code='en_us', pending=False, expected=None):
 t=translations(code); parts=[]
 command='/carpet setDefault '+key+' '+(expected or value)
 file='redvein.yml' if key in ('hopperCounters','movableAmethyst') else 'carpet/general.yml'
 response=chat('carpet '+key+' '+value, t['settings.command.change_permanently'],command,file,
               t['menu.pending' if pending else 'menu.temporary'],components=parts)
 target=button(parts[0],t['settings.command.change_permanently'])
 assert target==command,(target,command,response[-320:])
 return target[1:]

def message(msg, expected):
 send(ids['SERVERBOUND_CHAT'],string(msg)+struct.pack('>qq',int(time.time()*1000),0)+bytes(6))
 deadline=time.time()+6
 while time.time() < deadline:
  i,b=recv()
  if i==ids['CLIENTBOUND_DISCONNECT']:raise ValueError(b.read(250))
  if i==ids['CLIENTBOUND_KEEP_ALIVE']:send(ids['SERVERBOUND_KEEP_ALIVE'],b.read())
  if i in [ids['CLIENTBOUND_SYSTEM_CHAT'],ids['CLIENTBOUND_PLAYER_CHAT'],ids['CLIENTBOUND_DISGUISED_CHAT']]:
   r=b.read()
   if expected.encode() in r:
    print('chat',msg,'->',expected, 'packet',i);return i
   assert msg.encode() not in r,(msg,r)
 raise AssertionError(msg)
mode=sys.argv[3]
if mode=='menu':
 chat('carpet', '/carpet list creative', '[已接入]', '/carpet list implemented', '语言 (language)')
 chat('carpet list', '/carpet list 2', str(495-len(OMITTED)))
 names=sorted(re.findall(r'^\| `(\w+)` .*?\| (?:已接入|Leaves 共享|原版内置|测试专用) \|$', Path('notes/Carpet规则索引.md').read_text(),re.M))
 assert len(names)==494
 names=[n for n in names if n not in OMITTED]
 assert len(names)==494-len(OMITTED)
 pages=(len(names)+7)//8
 for p in range(1,pages+1):
  r=chat('carpet list implemented '+str(p),'返回分类',f'{p}/{pages}',f'已接入 ({len(names)})',*names[(p-1)*8:p*8])
  assert '仅保存和同步'.encode() not in r
 chat('carpet simpleInGameCalculator','/carpet removeDefault simpleInGameCalculator','=1+2*3')
 chat('carpet hardcodeTNTangle','/carpet removeDefault hardcodeTNTangle','弧度')
 chat('carpet thickFungusGrowth','/carpet removeDefault thickFungusGrowth','6%','[random]','[all]')
 chat('carpet fakePlayerAutoFish','/carpet removeDefault fakePlayerAutoFish','主手持钓鱼竿')
 chat('carpet chainStone','/carpet removeDefault chainStone','末地烛','stick_to_all')
 chat('carpet fillUpdates','/carpet removeDefault fillUpdates','严格放置')
 chat('carpet interactionUpdates','/carpet removeDefault interactionUpdates','容器掉落')
 chat('carpet flippinCactus','/carpet removeDefault flippinCactus','副手持仙人掌','潜行右击','北、东、南、西、上、下')
 chat('carpet rotatorBlock','/carpet removeDefault rotatorBlock','不消耗仙人掌')
 chat('carpet mergeTNT','/carpet removeDefault mergeTNT','按数量爆炸')
 chat('carpet lagFreeSpawning','/carpet removeDefault lagFreeSpawning','同一轮尝试')
 chat('carpet movableBlockEntities','/carpet removeDefault movableBlockEntities','双箱成对移动')
 chat('carpet scheduledRandomTickStem','/carpet removeDefault scheduledRandomTickStem','洞穴藤蔓')
 chat('carpet scheduledRandomTickAllPlants','/carpet removeDefault scheduledRandomTickAllPlants','只判定一次')
 chat('carpet meekEnderman','/carpet removeDefault meekEnderman','Paper 事件处理后')
 chat('carpet silverFishDropGravel','/carpet removeDefault silverFishDropGravel','成功生成')
 chat('carpet disableWaterFreezes','/carpet removeDefault disableWaterFreezes','保留已有的冰')
 chat('carpet tntPowerController','/carpet removeDefault tntPowerController','0 到 128')
 chat('carpet repeaterHalfDelay','/carpet removeDefault repeaterHalfDelay','普通红石矿石')
 chat('carpet voidDamageIgnorePlayer','/carpet removeDefault voidDamageIgnorePlayer','creative,spectator')
 chat('carpet fireworkRocketUseCooldown','/carpet removeDefault fireworkRocketUseCooldown','5 游戏刻')
 chat('carpet noCakeEating','/carpet removeDefault noCakeEating','蜡烛蛋糕')
 chat('carpet customPiglinBarteringTime','/carpet removeDefault customPiglinBarteringTime','119 刻')
 chat('carpet netherWaterPlacement','/carpet removeDefault netherWaterPlacement','发射器仍按原规则处理')
 chat('carpet disableRespawnBlocksExplode','/carpet removeDefault disableRespawnBlocksExplode','稻草床')
 chat('carpet xpTrackingDistance','/carpet removeDefault xpTrackingDistance','0 到 128 格')
 chat('carpet powerfulExpMending','/carpet removeDefault powerfulExpMending','向上取整')
 chat('carpet mitePearl','/carpet removeDefault mitePearl','5%')
 chat('carpet forceOpenContainer','/carpet removeDefault forceOpenContainer','[shulker_box]','[any]','上锁')
 chat('carpet hopperSuctionDisabled','/carpet removeDefault hopperSuctionDisabled','仍可输出')
 chat('carpet dropperNoItemCost','/carpet removeDefault dropperNoItemCost','向容器传输')
 chat('carpet easyRefreshTrades','/carpet removeDefault easyRefreshTrades','主手未持绿宝石块')
 chat('carpet blueSkullController','/carpet removeDefault blueSkullController','[never]','[surely]','moreBlueSkulls')
 chat('carpet easyCompost','/carpet removeDefault easyCompost','增加一层')
 chat('carpet itemAntiExplosion','/carpet removeDefault itemAntiExplosion','[no_blast_wave]','击退')
 chat('carpet testRule','/carpet removeDefault testRule','测试专用','ams.testRule')
 chat('carpet ctrlQCraftingFix','/carpet removeDefault ctrlQCraftingFix','26.3 已内置','carpet.ctrlQCraftingFix')
 print(f'PASS {pages} pages, {len(names)} implemented, descriptions, native and test labels')
if mode=='profile':
 chat('profile health 20','world total','Profiling health for 20 ticks','Average tick work','20 ticks','chunks','entities','scheduled blocks/fluids')
 chat('profile entities 20','Top 10 CPU hogs','Profiling entities for 20 ticks','Top 10 counts','entity: minecraft:')
 chat('profile','Profiling health for 100 ticks','Profiling health for 100 ticks')
 chat('profile entities 20','Average tick work','already running','100 ticks')
 print('PASS profile health, entities, default and exclusive window')
if mode=='denied':
 chat('profile health 20','command.unknown','command.unknown')
 print('PASS profile denied')
if mode=='calculator':
 for msg,ans in [('=1+2*3','1+2*3 = 7'),('=sqrt(81)+0.25','sqrt(81)+0.25 = 9.25'),('=1/0','Calculator error:'),('=sqrt(-1)','Calculator error:'),('=2^3^2','2^3^2 = 512')]:
  assert message(msg,ans)==ids['CLIENTBOUND_SYSTEM_CHAT']
 print('PASS calculator chat')
if mode=='chat':
 message('=1+2*3','=1+2*3')
 print('PASS ordinary chat when off')

def complete(command, expected, hidden=()):
 time.sleep(.2)
 send(ids['SERVERBOUND_COMMAND_SUGGESTION'],vi(417)+string(command))
 deadline=time.time()+6
 while time.time()<deadline:
  i,b=recv()
  if i==ids['CLIENTBOUND_DISCONNECT']:raise ValueError(b.read(250))
  if i==ids['CLIENTBOUND_KEEP_ALIVE']:send(ids['SERVERBOUND_KEEP_ALIVE'],b.read())
  if i!=ids['CLIENTBOUND_COMMAND_SUGGESTIONS'] or read(b)!=417:continue
  start,length,count=read(b),read(b),read(b)
  words=[]
  for _ in range(count):
   words.append(b.read(read(b)).decode())
   assert b.read(1)==bytes(1),'unexpected tooltip for '+words[-1]
  print('completion',repr(command),start,length,words,flush=True)
  assert all(w in words for w in expected) and not any(w in words for w in hidden),words
  return
 raise AssertionError('no suggestion packet: '+command)
if mode=='scriptfull':
 assert name=='CarpetTester' and port!=25565
 complete('/script ',['run','invoke','in','load','load_app','list','unload','globals','event','scan','fill','stop','download'])
 def value(expression,want):
  result=chat('script run '+expression,' = ')
  assert b'\x08'+utf('text')+utf(want) in result and b'Error while evaluating' not in result,(expression,result[-350:])
 value('40+2','42')
 value('plugin_leavesselftest__next_tick()','42')
 value("plugin_leavesselftest__echo(5,'hello',[6])",'[5, hello, [6]]')
 value("query(player(),'name')",'CarpetTester')
 value("if(run('time query gametime'):0>0,1,0)",'1')
 value('task_join(task(_() -> 6*7))','42')
 directory=Path('.verify/world/scripts')
 assert directory.is_dir() and not directory.is_symlink()
 lib=directory/'rsc_probe_lib.scl'
 app=directory/'rsc_probe.sc'
 created=[]
 objective=False
 loaded=False
 try:
  for f,code in ((lib,'triple(v) -> v*3;'),(app,"__config() -> {'scope' -> 'global'}; import('rsc_probe_lib','triple'); global_n = 0; __on_tick() -> (global_n += 1); probe(v) -> triple(v) + if(global_n > 0, 1, 0);")):
   with f.open('x') as output:created.append(f);output.write(code)
  complete('/script load ',['rsc_probe','camera'],['rsc_probe_lib'])
  chat('script load_app rsc_probe','rsc_probe app loaded','rsc_probe app loaded')
  loaded=True
  time.sleep(.35)
  chat('script list','rsc_probe','rsc_probe')
  result=chat('script in rsc_probe invoke probe 14',' = ')
  assert b'\x08'+utf('text')+utf('43') in result,result[-300:]
  value("scoreboard_add('rsc_full')",'true')
  objective=True
  value("scoreboard('rsc_full','CarpetTester',17)",'0')
  value("scoreboard('rsc_full','CarpetTester')",'17')
  chat("script run 1+","Error while evaluating expression","Error while evaluating expression")
  value('7*6','42')
 finally:
  for f in reversed(created):f.unlink()
  if objective:send(ids['SERVERBOUND_CHAT_COMMAND'],string('scoreboard objectives remove rsc_full'))
  if loaded:chat('script unload rsc_probe','Removed rsc_probe app','Removed rsc_probe app')
 print('PASS native Scarpet expressions, plugin callbacks, nested commands, tasks, app imports, tick events, scoreboard writes and syntax recovery')
if mode=='script':
 assert name=='CarpetTester' and port!=25565
 complete('/script ',['run','invoke','in','load','load_app','list','unload'])
 chat('script run reduce(range(10),_a+_,0)','45','45')
 chat("script run print('Scarpet: hello'); map(range(4),_*_)",'[0, 1, 4, 9]','Scarpet: hello','[0, 1, 4, 9]')
 chat('script run loop(900000000,_)','execution limit','Script error:','execution limit')
 chat('script run 1+','Script error:','Script error:')
 chat('script run 13*17','221','221')
 directory=Path('.verify/world/scripts')
 assert not directory.is_symlink()
 existed=directory.exists();directory.mkdir(exist_ok=True)
 app=directory/'wire_math.sc';lib=directory/'wire_lib.scl';example=directory/'wire_sctest.sc'
 created=[]
 try:
  for file,code in [(lib,'triple(x) -> x*3;'),(app,"import('wire_lib','triple'); global_n=1; up(n)->(global_n+=triple(n);global_n); _private()->1;"),(example,Path(__file__).with_name('fixtures').joinpath('sctest.sc').read_text())]:
   with file.open('x') as f:created.append(file);f.write(code)
  complete('/script load ',['wire_math','wire_sctest'],['wire_lib'])
  chat('script load_app wire_math','Loaded app: wire_math','Loaded app: wire_math')
  complete('/script in wire_math invoke ',['up'],['_private'])
  chat('script in wire_math invoke up 14','43','43')
  chat('script in wire_math run global_n+2','45','45')
  chat('script in wire_math invoke _private','Unknown or private','Unknown or private function: _private')
  chat('script load wire_sctest','Loaded app: wire_sctest','Loaded app: wire_sctest')
  chat('script in wire_sctest run __config()','test_shapes','shapes <duration>','test_shapes')
  chat('script list','wire_sctest','wire_math','wire_sctest')
 finally:
  for file in reversed(created): file.unlink()
  if not existed:directory.rmdir()
  for appname in ['wire_sctest','wire_math']:chat('script unload '+appname,appname,appname)
 chat('script list','(none)','Loaded apps: (none)')
 print('PASS Scarpet results, print, error recovery, limits, local .sc/.scl, invoke, suggestions and upstream sctest.sc __config only')
if mode=='scriptworld':
 assert name=='CarpetTester' and port!=25565
 def result(code,expected):
  reply=chat('script run '+code,expected,expected)
  assert b'Script error:' not in reply,reply[:300]
 result('triple(x)->x*3;triple(14)','42')
 result('coords(x,y,z)->[x,y,z];coords(7,8,9)','[7, 8, 9]')
 result('[current_dimension(),loaded(x,y,z),type(block(x,y,z))]','[overworld, true, block]')
 result('pos(block([x,y,z]))==[floor(x),floor(y),floor(z)]','true')
 result("pos_offset([7,8,9],'down',2)",'[7, 6, 9]')
 result("block_state(block('oak_log[axis=z]'),'axis')",'z')
 result("emitted_light(block('glowstone'))",'15')
 result('loaded(12000000,64,-12000000)','false')
 result('length(neighbours(x,y,z))','6')
 result('length(map(rect([x,y,z]),_))','27')
 result('length(map(diamond([x,y,z],2,1),_))','15')
 result('scan(x,y,z,1,0,1,pos(_)==[_x,_y,_z])','9')
 result("volume([7,100,8],[6,100,7],type(_)=='block')",'4')
 chat('script run scan([12000000,64,-12000000],[0,0,0],true)','Chunk is not loaded','Script error:')
 chat('script run block(12000000,64,-12000000)','Chunk is not loaded','Script error:')
 result('loaded(12000000,64,-12000000)','false')
 print('PASS coordinate arguments, block queries and iterators over loopback, unloaded chunk unchanged')
if mode=='scriptenvironment':
 assert name=='CarpetTester' and port!=25565
 def result(code,expected):
  reply=chat('script run '+code,expected,expected)
  assert b'Script error:' not in reply,reply[:300]
 result("[type(weather()),weather('rain')>=0,inhabited_time([x,y,z])>=0]",'[string, true, true]')
 result("[type(top('surface',x,y,z)),loaded_status(x,y,z)>0,type(loaded_ep(x,y,z))]",'[number, true, bool]')
 result("[biome('minecraft:plains'),type(biome(x,y,z)),biome('plains','precipitation')]",'[plains, string, rain]')
 result("[block_tags('oak_log','logs'),block_tags('stone','logs'),length(block_list('logs'))>0]",'[true, false, true]')
 chat("script run weather('rain',1000)",'read-only','Script error:')
 for call in ["top('surface',12000000,64,-12000000)","inhabited_time(12000000,64,-12000000)","biome(12000000,64,-12000000)"]:
  chat('script run '+call,'Chunk is not loaded','Script error:')
 result('[loaded_status([12000000,64,-12000000]),loaded_ep(12000000,64,-12000000)]','[0, false]')
 print('PASS Scarpet weather, biome, height, chunk activity and block tag queries over loopback')
if mode=='scriptentities':
 assert name=='CarpetTester' and port!=25565
 def result(code,expected):
  reply=chat('script run '+code,expected,expected)
  assert b'Script error:' not in reply,reply[:300]
 result("[type(p),p==player(),player('CarpetTester')==p,p~'type',query(p,'name')]",'[entity, true, true, player, CarpetTester]')
 result("[entity_id(p~'uuid')==p,entity_id(p~'id')==p,pos(p)==query(p,'pos'),p~'dimension']",'[true, true, true, overworld]')
 result("length(entity_area('player',p,[1,1,1]))==1 && query(p,'health')>0 && query(p,'selected_slot')>=0",'true')
 result("[inventory_size(p),inventory_size('CarpetTester'),inventory_size('equipment',p),inventory_size('enderchest',p),inventory_size('enderchest_CarpetTester')]",'[43, 43, 6, 27, 27]')
 result("[length(inventory_get(p)),length(inventory_get('equipment',p)),inventory_get(p,43),inventory_size(player('Missing_123'))]",'[43, 6, null, null]')
 result("query(p,'holds')==inventory_get('equipment',p,0) && query(p,'holds','offhand')==inventory_get(p,40)",'true')
 result("[stack_limit('stone'),item_tags('oak_log','logs'),get(crafting_remaining_item('milk_bucket'),0)]",'[64, true, bucket]')
 chat('script run inventory_get(12000000,64,-12000000)','Chunk is not loaded','Script error:')
 result("loaded(12000000,64,-12000000)",'false')
 print('PASS executor, player ID and UUID, area, player inventories, item tags and no forced chunk load')
if mode=='scriptscores':
 assert op and port!=25565
 token='sc'+format(time.time_ns(),'x')[-10:]
 bar='leavestest:'+token
 def send_command(cmd):
  time.sleep(.15)
  send(ids['SERVERBOUND_CHAT_COMMAND'],string(cmd))
 def result(code,expected):
  reply=chat('script run '+code,expected,expected)
  assert b'Script error:' not in reply,reply[:300]
 absent=f"[scoreboard('{token}'),team_list('{token}'),bossbar('{bar}','value')]"
 result(absent,'[null, null, null]')
 try:
  send_command('scoreboard objectives add '+token+' dummy')
  send_command('scoreboard players set @s '+token+' 42')
  send_command('team add '+token)
  send_command('team join '+token+' '+token)
  send_command('bossbar add '+bar+' "Test"')
  send_command('bossbar set '+bar+' players @s')
  send_command('bossbar set '+bar+' value 21')
  result(f"[scoreboard('{token}',p),scoreboard('{token}','Missing120'),scoreboard_property('{token}','criterion')]",'[42, null, dummy]')
  result(f"[team_list('{token}'),team_property('{token}','friendlyFire')]",f'[[{token}], true]')
  result(f"[bossbar('{bar}','players')==[p],bossbar('{bar}','value'),bossbar('{bar}','name')]",'[true, 21, Test]')
  chat(f"script run scoreboard('{token}',p,777)",'Script error:','only supports reading scores')
  chat(f"script run bossbar('{bar}','remove')",'Script error:','Cannot modify a bossbar')
  result(f"[scoreboard('{token}',p),length(scoreboard('{token}')),bossbar('{bar}','value')]",'[42, 1, 21]')
 finally:
  send_command('bossbar remove '+bar)
  send_command('team remove '+token)
  send_command('scoreboard objectives remove '+token)
  result(absent,'[null, null, null]')
 print('PASS live player score, team, bossbar viewers, no implicit creation, denied mutations and cleanup')
if mode=='scriptguest':
 assert name=='CarpetGuest' and port!=25565
 chat('script list','(none)','Loaded apps: (none)')
 for cmd in ['run 1','run weather()','run biome()','run query(p,\'health\')','run inventory_get(p)','run scoreboard()','run bossbar()','load wire_math','load_app wire_math','invoke test','in wire_math run 1','unload wire_math']:
  # Guest commands are subject to the vanilla spam counter. Keep the server limit intact.
  time.sleep(.4)
  chat('script '+cmd,'command.','command.')
 print('PASS guest cannot execute scripts or manage apps even with ACE 0')
if mode=='spawnmodes':
 assert name=='CarpetTester' and port!=25565
 complete('/player ',['p_Steve_t','p_Alex_t'],['Steve','Alex','TestBot001'])
 complete('/player Wire spawn in ',['survival','creative','adventure','spectator'])
 chat('player Wire spawn in adventure','p_Wire_t spawned','Carpet player p_Wire_t spawned')
 try:chat('player list','p_Wire_t','Carpet (1) p_Wire_t')
 finally:chat('player p_Wire_t kill','p_Wire_t kill','Carpet player p_Wire_t kill')
 print('PASS OP spawn mode completion, affixed names, list and kill by final name')
if mode=='languages':
 assert op and port!=25565
 packs={'en_us':'Modified rules','zh_tw':'已修改的規則','fr_fr':'Règles modifiées','es_ar':'Reglas modificadas','pt_br':'Regras alteradas','zh_cn':'已修改的规则'}
 complete('/carpet language ',[*packs,'auto'])
 def check_home(code,auto=False):
  t=translations(code);label=t['menu.language']+': '+('auto → ' if auto else '')+code
  r=chat('carpet','/carpet list creative',label,packs[code],t['category.implemented'],t['settings.command.browse_categories'],'/carpet language')
  if not code.startswith('zh'):assert not any(s.encode() in r for s in ('已修改','已接入','语言 (language)','語言 (language)'))
  chat('player','/player list',t['player.spawnHint'],'/player Steve spawn')
 def check_setting(command,mode,code):
  t=translations(code)
  r=chat(command,'/carpet setDefault language auto',t['rule.language.name'],t['rule.language.desc'],t['menu.language']+': '+('auto → ' if mode=='auto' else '')+code,'['+mode+']')
  assert r.count(b'underlined')==1 and b'dark_green' not in r
  assert ('  language: '+mode+'\n') in Path('.verify/carpet/general.yml').read_text()
 check_home('zh_cn')
 try:
  send(ids['SERVERBOUND_CLIENT_INFORMATION'],client_info('zh_cn'))
  for code in packs:
   t=translations(code)
   check_setting('carpet setDefault language '+('EN-US' if code=='en_us' else code),code,code)
   change_offer('stringDupeReintroduced','true',code)
   reset=chat('carpet stringDupeReintroduced false','stringDupeReintroduced')
   assert t['settings.command.change_permanently'].encode() not in reset,code
   check_home(code)
   chat('carpet language','/carpet removeDefault language',t['menu.default'],t['menu.saved'],t['menu.reset'],t['menu.auto'])
   chat('carpet list implemented 2','/carpet list implemented 3',t['menu.previous'],t['menu.next'],t['menu.home'])
   for rule in ('xpTrackingDistance','forceOpenContainer','disableRespawnBlocksExplode','itemAntiExplosion','easyRefreshTrades','blueSkullController'):
    chat('carpet '+rule,'/carpet removeDefault '+rule,t['rule.'+rule+'.name'],t['rule.'+rule+'.desc'])
   chat('script list',t['script.empty'],t['script.apps']%t['script.empty'])
   chat('carpet optimizedTNT','/carpet removeDefault optimizedTNT',t['rule.optimizedTNT.desc'])
   for rule in ['scheduledRandomTickStem','staringEndermanNotAngry','disableWaterFreezes','silverFishDropGravel',
                'repeaterHalfDelay','tntPowerController','voidDamageIgnorePlayer','fireworkRocketUseCooldown','noCakeEating','customPiglinBarteringTime']:
    chat('carpet '+rule,'/carpet removeDefault '+rule,t['rule.'+rule+'.name'],t['rule.'+rule+'.desc'])
   chat('carpet flippinCactus','/carpet removeDefault flippinCactus',t['rule.flippinCactus.desc'])
   chat('carpet fakePlayerAutoFish','/carpet removeDefault fakePlayerAutoFish',t['rule.fakePlayerAutoFish.desc'])
   for rule in ('ctrlQCraftingFix', 'cauldronBlockItemInteractFix', 'minecartFullDropBackport', 'testRule'):
    label=t['menu.test' if rule=='testRule' else 'menu.native']
    info=chat('carpet '+rule,'/carpet removeDefault '+rule,label,t['rule.'+rule+'.name'])
    assert t['menu.storage'].encode() not in info,(code,rule)
   chat('carpet language unsupported','zh_tw, auto',t['error.options'].split('%s')[0])
   assert ('  language: '+code+'\n') in Path('.verify/carpet/general.yml').read_text()
   chat('carpet NotARule','NotARule',t['error.unknownRule']%'NotARule')
   ams_desc=t.get('rule.amsNetworkProtocol.desc',translations('en_us')['rule.amsNetworkProtocol.desc'])
   # Upstream translations mention leaves.yml. The menu substitutes the active config file.
   ams_desc=ams_desc.replace('leaves.yml','redvein.yml')
   ams=chat('carpet amsNetworkProtocol','/carpet removeDefault amsNetworkProtocol',ams_desc)
   assert b'leaves.yml' not in ams,code
   assert t['menu.storage'].encode() not in ams,code
   chat('player NoSuchBot stop','NoSuchBot',t['player.noAccess']%'NoSuchBot')
   print('PASS fixed',code)
  check_setting('carpet setDefault language auto','auto','zh_cn')
  for locale,code in [('zh_tw','zh_tw'),('de_de','en_us'),('fr_ca','fr_fr')]:
   send(ids['SERVERBOUND_CLIENT_INFORMATION'],client_info(locale));check_home(code,True)
  chat('carpet list poussée',translations('fr_fr')['menu.home'],'pushLimit')
  subprocess.run([sys.executable,__file__,str(port),'UpdateTester','languagewire'],check=True,timeout=25)
  check_home('fr_fr',True)
  check_setting('carpet removeDefault language','en_us','en_us')
  check_home('en_us')
 finally:check_setting('carpet setDefault language zh_cn','zh_cn','zh_cn')
 print('PASS six fixed locales, live auto mode, two simultaneous clients, validation, reset and persistence')
if mode=='saveclick':
 assert port!=25565 and op
 rules=Path('.verify/carpet/general.yml')
 invalid=chat('carpet xpTrackingDistance 128.5','0 to 128')
 assert translations('en_us')['settings.command.change_permanently'].encode() not in invalid
 for key,val,default,canonical in [('stringDupeReintroduced','true','false','true'),('testRule','true','false','true'),
                                   ('xpTrackingDistance','64.50','8.0','64.5'),('largeShulkerBox','true','false','true')]:
  before=rules.read_text()
  assert ('\n  '+key+': '+default+'\n') in before,key
  try:
   target=change_offer(key,val,pending=key=='largeShulkerBox',expected=canonical)
   assert rules.read_text()==before,'save before click '+key
   saved=chat(target,key)
   assert ('\n  '+key+': '+canonical+'\n') in rules.read_text(),key
   assert translations('en_us')['settings.command.change_permanently'].encode() not in saved
  finally:
   chat('carpet removeDefault '+key,key)
  assert ('\n  '+key+': '+default+'\n') in rules.read_text(),key
 before=Path('.verify/redvein.yml').read_text()
 try:
  target=change_offer('hopperCounters','true')
  assert Path('.verify/redvein.yml').read_text()==before
  chat(target,'hopperCounters')
  assert Path('.verify/redvein.yml').read_text()!=before
 finally:chat('carpet removeDefault hopperCounters','hopperCounters')
 parts=[]
 chat('carpet stringDupeReintroduced','/carpet setDefault stringDupeReintroduced true',components=parts)
 menu=button(parts[0],'true')
 assert menu=='/carpet setDefault stringDupeReintroduced true',menu
 try:
  chat(menu[1:],'/carpet setDefault stringDupeReintroduced false','Current value: true')
  assert '\n  stringDupeReintroduced: true\n' in rules.read_text()
 finally:chat('carpet removeDefault stringDupeReintroduced','stringDupeReintroduced')
 print('PASS permanent chat buttons, typed value normalization, restart-only preview and existing menu save')
if mode=='playerhelp':
 complete('/player ',['Steve','Alex','list',name],['TestBot001'])
 complete('/player '+name+' ',['shadow','respawn','wakeUp'])
 complete('/player St',['Steve'],['Alex','TestBot001'])
 complete('/player Steve ',['spawn','attack','move','kill'])
 chat('player','/player list','/player Steve spawn','suggest_command','/player <name> attack')
 chat('player list','/player list','Carpet (0)','/player Steve spawn')
 def check_fishing(current, saved):
  chat('carpet:carpet fakePlayerAutoFish','/carpet removeDefault fakePlayerAutoFish',
       'Current value: '+current+'  Default: false  Saved: '+saved)
  assert '\n  fakePlayerAutoFish: '+saved+'\n' in Path('.verify/carpet/general.yml').read_text()
 check_fishing('false','false')
 try:
  chat('carpet:carpet fakePlayerAutoFish true','fakePlayerAutoFish','Current value: true')
  check_fishing('true','false')
  chat('carpet:carpet setDefault fakePlayerAutoFish true','fakePlayerAutoFish')
  check_fishing('true','true')
  target=change_offer('fakePlayerAutoFish','false')
  check_fishing('false','true')
  saved=chat(target,'fakePlayerAutoFish')
  assert translations('en_us')['settings.command.change_permanently'].encode() not in saved
  check_fishing('false','false')
  chat('carpet:carpet carpetAlwaysSetDefault true','carpetAlwaysSetDefault')
  assert '\n  carpetAlwaysSetDefault: true\n' in Path('.verify/carpet/general.yml').read_text()
  chat('carpet:carpet fakePlayerAutoFish true','fakePlayerAutoFish')
  check_fishing('true','true')
  chat('carpet:carpet carpetAlwaysSetDefault false','carpetAlwaysSetDefault')
  chat('carpet:carpet carpetAlwaysSetDefault','Current value: false  Default: false  Saved: true')
  assert '\n  carpetAlwaysSetDefault: true\n' in Path('.verify/carpet/general.yml').read_text()
  chat('carpet:carpet fakePlayerAutoFish false','fakePlayerAutoFish')
  check_fishing('false','true')
 finally:
  chat('carpet:carpet removeDefault carpetAlwaysSetDefault','carpetAlwaysSetDefault')
  chat('carpet:carpet removeDefault fakePlayerAutoFish','fakePlayerAutoFish')
 check_fishing('false','false')
 print('PASS temporary chat and namespaced edits, permanent click, explicit save and automatic defaults')
 complete('/carpet:player St',['Steve'])
 chat('carpet:player Steve spawn','Steve spawned','Carpet player Steve spawned')
 try:
  complete('/player ',['Steve','Alex','list',name],['TestBot001'])
  for root in ['player','minecraft:player','carpet:player']:
   chat(root+' list','Carpet (1) Steve','Carpet (1) Steve')
 finally:chat('player Steve kill','Steve kill','Carpet player Steve kill')
 print('PASS default ops with self completion, real-player actions, clickable help, spawn and bot-only list')
if mode=='owner':
 chat('player WireBot spawn','WireBot spawned','Carpet player WireBot spawned')
 complete('/player ',['Steve','Alex','WireBot',name],['TestBot001'])
 complete('/player '+name+' ',['shadow','respawn','wakeUp'])
 for cmd in ['hotbar 7','move forward','move','turn 35 10','attack interval 12','use continuous','stop']:
  expected='Carpet player WireBot '+cmd.split()[0]
  chat('player WireBot '+cmd,expected,expected)
 chat('player list','WireBot','Carpet (1) WireBot')
 chat('player PowerBot spawn in creative','command.','command.')
 chat('player RemoteBot spawn at 5 -60 5','command.','command.')
 print('PASS owner commands and remote spawn restriction')
if mode=='other':
 complete('/player ',['Steve','Alex',name],['WireBot','TestBot001'])
 chat('player list','Carpet (0)','Carpet (0)')
 complete('/player '+name+' ',['shadow','respawn','wakeUp'])
 for cmd in ['stop','kill','hotbar 1','shadow']:
  chat('player WireBot '+cmd,'No manageable','No manageable Carpet player named WireBot')
 print('PASS other player cannot list or control owner bot')
if mode=='admin':
 chat('player WireBot kill','WireBot kill','Carpet player WireBot kill')
 chat('player TestBot001 kill','No manageable','No manageable Carpet player named TestBot001')
 print('PASS admin control and Leaves isolation')

if mode=='updates':
 # Only run on the disposable loopback flat server with its default rules, using an empty last hotbar slot.
 assert name=='UpdateTester' and port!=25565
 def action(cmd):
  time.sleep(.12);send(ids['SERVERBOUND_CHAT_COMMAND'],string(cmd))
 def teleport(target):
  action('tp @s '+target);deadline=time.time()+6
  while time.time()<deadline:
   i,b=recv()
   if i==ids['CLIENTBOUND_DISCONNECT']:raise ValueError(b.read(250))
   if i==ids['CLIENTBOUND_KEEP_ALIVE']:send(ids['SERVERBOUND_KEEP_ALIVE'],b.read())
   if i==ids['CLIENTBOUND_PLAYER_POSITION']:
    tid=read(b);xyz=b.read(24);b.read(24);rot=b.read(8)
    time.sleep(.12);send(ids['SERVERBOUND_ACCEPT_TELEPORTATION'],vi(tid)+xyz+rot);return
  raise AssertionError('teleport timed out')
 def require(conditions):
  action('execute '+conditions+' run tellraw @s "fixture-ok"')
  chat('tellraw @s "barrier"','barrier','fixture-ok')
  print('PASS',conditions)
 def pos(y):return struct.pack('>Q',(8<<38)|(8<<12)|y)
 def use(y,seq):
  send(ids['SERVERBOUND_USE_ITEM_ON'],vi(0)+pos(y)+vi(1)+struct.pack('>fff??',.5,1,.5,False,False)+vi(seq))
 clean='if entity @s[gamemode=survival] unless items entity @s weapon.mainhand * if block 8 139 8 air if block 8 140 8 air if block 9 140 8 air'
 send(ids['SERVERBOUND_SET_CARRIED_ITEM'],struct.pack('>h',8))
 require(clean)
 try:
  action('gamemode creative');teleport('8.5 140 10.5 180 32')
  action('setblock 8 139 8 stone');action('item replace entity @s weapon.mainhand with redstone_block')
  for seq,flag in [(1,'false'),(3,'true')]:
   chat('carpet interactionUpdates '+flag,'interactionUpdates',flag)
   action('setblock 9 140 8 redstone_lamp strict');time.sleep(.15);use(139,seq)
   require(f'if block 8 140 8 redstone_block if block 9 140 8 redstone_lamp[lit={flag}]')
   send(ids['SERVERBOUND_PLAYER_ACTION'],vi(0)+pos(140)+bytes([3])+vi(seq+1))
   require('if block 8 140 8 air');action('setblock 9 140 8 air strict')
  action('item replace entity @s weapon.mainhand with cactus');action('setblock 8 140 8 oak_log')
  chat('carpet flippinCactus true','flippinCactus','true');use(140,5)
  require('if block 8 140 8 oak_log[axis=x] if items entity @s weapon.mainhand cactus')
  action('setblock 8 140 8 observer[facing=north] strict')
  for seq,face in enumerate(['east','south','west','up','down','north'],6):
   use(140,seq);require(f'if block 8 140 8 observer[facing={face}] if items entity @s weapon.mainhand cactus')
  send(ids['SERVERBOUND_PLAYER_INPUT'],bytes([32]));time.sleep(.2);use(140,12)
  require('if block 8 140 8 observer[facing=south] if items entity @s weapon.mainhand cactus')
 finally:
  send(ids['SERVERBOUND_PLAYER_INPUT'],bytes([0]))
  action('carpet interactionUpdates true');action('carpet flippinCactus false')
  for p in ['8 140 8','9 140 8','8 139 8']:action('setblock '+p+' air strict')
  action('item replace entity @s weapon.mainhand with air');teleport('0 -60 0 0 0');action('gamemode survival')
  require(clean)
  send(ids['SERVERBOUND_SET_CARRIED_ITEM'],struct.pack('>h',0))
 print('PASS update and rotation packets over loopback')

if mode=='pistons':
 # Real power updates and the normal server tick queue, in the isolated flat world's loaded spawn chunk.
 assert name=='UpdateTester' and port!=25565
 def action(cmd):
  time.sleep(.14);send(ids['SERVERBOUND_CHAT_COMMAND'],string(cmd))
 def require(conditions):
  action('execute '+conditions+' run tellraw @s "piston-ok"')
  chat('tellraw @s "barrier"','barrier','piston-ok')
  print('PASS',conditions)
 clean=' '.join(f'if block {x} 155 8 air' for x in range(6,10))+' unless entity @e[type=item,x=5,y=152,z=6,dx=6,dy=5,dz=4]'
 def barrel(x):
  return f'if block {x} 155 8 barrel if items block {x} 155 8 container.8 diamond if data block {x} 155 8 Items[{{count:17}}] unless data block {x} 155 8 Items[1]'
 require(clean)
 try:
  chat('carpet movableBlockEntities false','movableBlockEntities','false')
  action('setblock 7 155 8 sticky_piston[facing=east]');action('setblock 8 155 8 barrel')
  action('item replace block 8 155 8 container.8 with diamond 17')
  action('setblock 6 155 8 redstone_block');time.sleep(.35)
  require('if block 7 155 8 sticky_piston[extended=false] if block 9 155 8 air '+barrel(8))
  action('setblock 6 155 8 air')
  chat('carpet movableBlockEntities true','movableBlockEntities','true')
  action('setblock 6 155 8 redstone_block');time.sleep(.35)
  require('if block 7 155 8 sticky_piston[extended=true] if block 8 155 8 piston_head '+barrel(9))
  action('setblock 6 155 8 air');time.sleep(.35)
  require('if block 7 155 8 sticky_piston[extended=false] if block 9 155 8 air '+barrel(8))
 finally:
  action('carpet movableBlockEntities false')
  for x in (6,7,8,9):action(f'setblock {x} 155 8 air strict')
  require(clean)
 print('PASS real redstone sticky piston cycle, 17 diamonds in slot 8, no drops')

if mode=='redstone':
 # The copper bulb records a short observer pulse, independent of network latency.
 assert name=='UpdateTester' and port!=25565
 keys=['observerNoDetection','tntIgnoreRedstoneSignal','tntPowerController','tntFuseDuration']
 def run_command(cmd):
  time.sleep(.15)
  send(ids['SERVERBOUND_CHAT_COMMAND'],string(cmd))
 def require(condition):
  run_command('execute '+condition+' run tellraw @s "redstone-ok"')
  chat('tellraw @s "barrier"','barrier','redstone-ok')
  print('PASS',condition)
 def rule(key,value):
  chat('carpet '+key+' '+value,key,key,value)
 tnt='@e[type=tnt,x=5,y=158,z=5,dx=7,dy=6,dz=7,limit=1]'
 empty=' '.join(f'if block {x} 160 8 air' for x in (7,8,9))+' unless entity '+tnt
 before=Path('.verify/carpet/general.yml').read_bytes()
 values=['false','false','-1.0','80']
 assert all(f'  {key}: {value}\n'.encode() in before for key,value in zip(keys,values))
 require(empty)
 try:
  rule('observerNoDetection','true')
  run_command('setblock 7 160 8 copper_bulb')
  run_command('setblock 8 160 8 observer[facing=east]')
  run_command('setblock 9 160 8 stone')
  time.sleep(.45)
  require('if block 7 160 8 copper_bulb[lit=false] if block 9 160 8 stone')
  rule('observerNoDetection','false')
  run_command('setblock 9 160 8 air')
  time.sleep(.45)
  require('if block 7 160 8 copper_bulb[lit=true] if block 8 160 8 observer[powered=false]')
  run_command('setblock 7 160 8 air')
  run_command('setblock 8 160 8 air')
  rule('tntPowerController','0.0')
  rule('tntFuseDuration','300')
  rule('tntIgnoreRedstoneSignal','true')
  run_command('setblock 8 160 8 tnt')
  run_command('setblock 7 160 8 redstone_block')
  require('if block 8 160 8 tnt unless entity '+tnt)
  run_command('setblock 7 160 8 air')
  rule('tntIgnoreRedstoneSignal','false')
  run_command('setblock 7 160 8 redstone_block')
  require('if block 8 160 8 air if entity '+tnt+' if data entity '+tnt+' {explosion_power:0.0f}')
  reply=chat('data get entity '+tnt+' fuse','commands.data.entity.query','commands.data.entity.query')
  # Vanilla formats the short value and its "s" suffix as separate text components.
  ticks=re.search(rb'\x08\x00\x04text\x00\x03([0-9]{3})\x00',reply)
  assert ticks and 200<=int(ticks[1])<=300 and b'\x08\x00\x04text\x00\x01s' in reply,reply[:400]
  print('PASS long fuse on live TNT')
 finally:
  run_command('kill '+tnt)
  for x in (7,8,9):run_command(f'setblock {x} 160 8 air strict')
  for key,value in zip(keys,values):rule(key,value)
  require(empty)
  assert Path('.verify/carpet/general.yml').read_bytes()==before
 print('PASS observer pulse and TNT ignition on the real server tick queue')

if mode=='containers':
 # Verify queued ticks and rule changes on real block entities using a disposable flat server.
 assert name=='UpdateTester' and port!=25565
 config=Path('.verify/carpet/general.yml')
 before=config.read_bytes()
 keys=('hopperSuctionDisabled','dropperNoItemCost')
 assert all(f'  {key}: false\n'.encode() in before for key in keys)
 def action(cmd):
  time.sleep(.15)
  send(ids['SERVERBOUND_CHAT_COMMAND'],string(cmd))
 def require(condition):
  action('execute '+condition+' run tellraw @s "container-ok"')
  chat('tellraw @s "barrier"','barrier','container-ok')
  print('PASS',condition)
 def rule(key,state):
  chat('carpet '+key+' '+state,key,key,state)
 places=['7 166 8','7 165 8','7 164 8','6 166 8','8 166 8']
 empty=' '.join('if block '+p+' air' for p in places)
 require(empty)
 try:
  rule(keys[0],'true')
  action('setblock 7 164 8 barrel')
  action('setblock 7 165 8 hopper[facing=down]')
  action('setblock 7 166 8 barrel')
  action('item replace block 7 166 8 container.0 with diamond')
  action('item replace block 7 165 8 container.0 with gold_ingot')
  time.sleep(.8)
  require('if items block 7 164 8 container.0 gold_ingot if items block 7 166 8 container.0 diamond unless data block 7 165 8 Items[0]')
  rule(keys[0],'false')
  time.sleep(1.35)
  require('if items block 7 164 8 container.1 diamond unless data block 7 166 8 Items[0]')
  action('setblock 7 165 8 air strict')
  rule(keys[1],'true')
  action('setblock 8 166 8 barrel')
  action('setblock 7 166 8 dropper[facing=east]')
  action('item replace block 7 166 8 container.0 with diamond 2')
  action('setblock 6 166 8 redstone_block')
  time.sleep(.5)
  require('if items block 8 166 8 container.0 diamond if data block 7 166 8 Items[{count:1}]')
 finally:
  for key in keys:rule(key,'false')
  for p in places:action('setblock '+p+' air strict')
  require(empty)
  assert config.read_bytes()==before
 print('PASS live hopper intake, continued output, hot re-enable, dropper transfer cost and cleanup')

if mode=='effects':
 # Toggle the rule after scheduling a coral death tick, then test item damage on the same server.
 assert name=='UpdateTester' and port!=25565
 config=Path('.verify/carpet/general.yml')
 before=config.read_bytes()
 assert b"  itemAntiExplosion: 'false'\n" in before and b"  undyingCoral: false\n" in before
 def action(cmd):
  time.sleep(.16)
  send(ids['SERVERBOUND_CHAT_COMMAND'],string(cmd))
 def require(condition):
  action('execute '+condition+' run tellraw @s "effects-ok"')
  chat('tellraw @s "effects-done"','effects-done','effects-ok')
  print('PASS',condition)
 def rule(key,state):
  chat('carpet '+key+' '+state,key,key,state)
 drop='@e[type=item,tag=leavestest_blast,limit=1]'
 coral='7 174 8'
 neighbor='8 174 8'
 empty=f'if block {coral} air if block {neighbor} air unless entity {drop}'
 require(empty)
 try:
  action('setblock '+coral+' tube_coral_block')
  action('setblock '+neighbor+' stone')
  rule('undyingCoral','true')
  time.sleep(5.25)
  require('if block '+coral+' tube_coral_block')
  rule('undyingCoral','false')
  action('setblock '+neighbor+' air')
  for setting,damage in [('true','explosion'),('no_blast_wave','player_explosion')]:
   rule('itemAntiExplosion',setting)
   action('summon item 7.5 178 8.5 {Item:{id:"minecraft:diamond",count:1},NoGravity:1b,Tags:["leavestest_blast"]}')
   require('if entity '+drop)
   action('damage '+drop+' 12 '+damage)
   require('if entity '+drop)
   action('damage '+drop+' 12 generic')
   require('unless entity '+drop)
  rule('itemAntiExplosion','false')
  action('summon item 7.5 178 8.5 {Item:{id:"minecraft:diamond",count:1},NoGravity:1b,Tags:["leavestest_blast"]}')
  require('if entity '+drop)
  action('damage '+drop+' 12 explosion')
  require('unless entity '+drop)
  time.sleep(1.5)
  require('if block '+coral+' dead_tube_coral_block')
 finally:
  action('kill '+drop)
  for p in (coral,neighbor):action('setblock '+p+' air strict')
  for key in ('undyingCoral','itemAntiExplosion'):rule(key,'false')
  require(empty)
  assert config.read_bytes()==before
 print('PASS live coral death ticks, dropped item explosion damage and cleanup')
