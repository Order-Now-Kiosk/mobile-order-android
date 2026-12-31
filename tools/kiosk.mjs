/* 키오스크가 없을 때 대신 쓰는 작은 키오스크. 계약대로만 부른다. 기기끼리 같은 상태를 보는 서버(Node 더미)에서만 쓸모가 있다.
   node tools/kiosk.mjs http://localhost:8787 [등록 번호]
   첫 줄: 휴대폰을 댈 주소. 그다음 한 줄에 하나씩 받는다:  scan ON1/coffee/…   claim hof_… [첫 메뉴의 새 수량]   pick(다른 손님이 메뉴를 담는다)   read   pay   decline   giveback   cancel(매니저가 취소한다)   refund REFUNDED|REJECTED   tag(주소를 새로) */
import readline from 'node:readline';

const [base,code='11111111']=process.argv.slice(2),A='0123456789ABCDEFGHJKMNPQRSTVWXYZ',b64=b=>Buffer.from(b).toString('base64url');
const id=p=>p+'_'+[...crypto.getRandomValues(new Uint8Array(26))].map((v,i)=>A[i?v&31:v&7]).join('');
const keys=await crypto.subtle.generateKey({name:'ECDSA',namedCurve:'P-256'},true,['sign']);
let token='',session,handoff,order,attempt,manager='';

async function call(method,path,body,who=token){
 const r=await fetch(base+path,{method,headers:{'x-client':'kiosk/1.0.0','content-type':'application/json',...(who&&{authorization:'Bearer '+who}),...(method!=='GET'&&{'idempotency-key':body.actionId??id('key')})},body:body&&JSON.stringify(body)});
 const text=await r.text(),v=text?JSON.parse(text):null;if(!r.ok)throw new Error(`${path} ${r.status} ${v?.code} ${v?.message}`);return v;
}
const {kty,crv,x,y}=await crypto.subtle.exportKey('jwk',keys.publicKey);
const device=await call('POST','/v1/devices',{code,publicKeyJwk:{kty,crv,x,y},appVersion:'1.0.0'}),dev=`/v1/devices/${device.deviceId}`;
const signedAt=new Date().toISOString(),nonce=id('non');
const signature=b64(await crypto.subtle.sign({name:'ECDSA',hash:'SHA-256'},keys.privateKey,Buffer.from(`${device.deviceId}.${signedAt}.${nonce}`)));
token=(await call('POST',dev+'/token',{signedAt,nonce,signature})).accessToken;
let ref;const tag=async()=>{ref=await call('POST',dev+'/connect-refs',{});console.log(ref.url)};
await tag();

const start=async()=>session=await call('POST','/v1/sessions',{storeId:device.storeId,channel:'KIOSK'});
const change=(cart,command)=>call('POST',`/v1/carts/${cart.cartId}/commands`,{actionId:id('act'),expectedRevision:cart.revision,source:'TOUCH',...command});
/** 메뉴를 받은 키오스크는 손님이 고친 수량까지 담아 주문을 만들고 카드를 기다린다 */
async function received(h,quantity){
 handoff=h;const c=quantity?await change(h.cart,{op:'SET_QUANTITY',lineId:h.cart.lines[0].lineId,quantity:Number(quantity)}):h.cart;
 order=await call('POST','/v1/orders',{sessionId:session.sessionId,cartId:c.cartId,expectedRevision:c.revision,expectedTotalWon:c.totalWon,fulfillment:c.fulfillment,handoffId:h.handoffId});
 attempt=await call('POST',`/v1/orders/${order.orderId}/payments`,{method:'TERMINAL_CARD',expectedAmountWon:order.totalWon,terminalId:device.terminalId});
}
const report=(result,more={})=>call('POST',`/v1/orders/${order.orderId}/payments/${attempt.attemptId}/result`,{result,amountWon:order.totalWon,terminalId:device.terminalId,...more});
const COMMANDS={
 tag,
 scan:async text=>{await start();await received(await call('POST','/v1/handoff-codes/claim',{sessionId:session.sessionId,code:text.split('/')[2]}))},
 claim:async(h,quantity)=>{await start();await received(await call('POST',`/v1/handoffs/${h}/claim`,{sessionId:session.sessionId,connectRef:ref.connectRef}),quantity)},
 pick:async()=>{await start();await change({cartId:session.cartId,revision:session.cartRevision},{op:'ADD',lines:[{itemId:'ame',options:{temp:['ice'],size:['l']},quantity:1}]})},
 read:()=>report('CARD_READ'),
 pay:()=>report('APPROVED',{terminalTxId:id('tx'),approvalNo:'30012345',approvedAt:new Date().toISOString(),cardName:'체험카드',maskedPan:'1234-56**-****-7890'}),
 decline:()=>report('DECLINED',{declineCode:'51'}),
 /** 앱이 되가져가겠다고 했다. 단말기를 거두고 돌려준다 */
 /** 점주가 PIN 을 넣고 전액을 돌려준다. 단말기의 결과는 refund 로 올린다 */
 cancel:async()=>{
  const {demo}=await (await fetch(base+'/ordernow.json')).json();
  if(!manager){const {challengeId}=await call('POST','/v1/auth/phone',{phone:demo.ownerPhone},'');manager=(await call('POST','/v1/auth/phone/verify',{challengeId,code:demo.smsCode},'')).tokens.accessToken}
  await call('POST',`/v1/orders/${order.orderId}/refunds`,{attemptId:attempt.attemptId,amountWon:order.totalWon,reason:'OTHER',pin:demo.staffPin},manager);
 },
 refund:async result=>call('POST',`/v1/refunds/${(await call('GET','/v1/orders/'+order.orderId)).refund.refundId}/result`,{result}),
 giveback:()=>call('POST',`/v1/orders/${order.orderId}/payments/${attempt.attemptId}/cancel`,{reason:'HANDOFF_RELEASED'}),
};
for await(const line of readline.createInterface({input:process.stdin})){
 const [name,...args]=line.trim().split(' ');if(!COMMANDS[name]){console.log('모르는 말');continue}
 try{await COMMANDS[name](...args);console.log('됨')}catch(e){console.log('안 됨 '+e.message)}
}
