/* 키오스크가 없을 때 대신 쓰는 작은 키오스크. 계약대로만 부른다. 기기끼리 같은 상태를 보는 서버(Node 더미)에서만 쓸모가 있다.
   node tools/kiosk.mjs http://localhost:8787 [등록 번호]
   첫 줄: 휴대폰을 댈 주소. 그다음 한 줄에 하나씩 받는다:  scan ON1/coffee/…   claim hof_…   read   pay   decline   giveback   tag(주소를 새로) */
import readline from 'node:readline';

const [base,code='11111111']=process.argv.slice(2),A='0123456789ABCDEFGHJKMNPQRSTVWXYZ',b64=b=>Buffer.from(b).toString('base64url');
const id=p=>p+'_'+[...crypto.getRandomValues(new Uint8Array(26))].map((v,i)=>A[i?v&31:v&7]).join('');
const keys=await crypto.subtle.generateKey({name:'ECDSA',namedCurve:'P-256'},true,['sign']);
let token='',session,handoff,order,attempt;

async function call(method,path,body){
 const r=await fetch(base+path,{method,headers:{'x-client':'kiosk/1.0.0','content-type':'application/json',...(token&&{authorization:'Bearer '+token}),...(method!=='GET'&&{'idempotency-key':id('key')})},body:body&&JSON.stringify(body)});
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
/** 메뉴를 받은 키오스크는 이어서 주문을 만들고 카드를 기다린다 */
async function received(h){
 handoff=h;const c=h.cart;
 order=await call('POST','/v1/orders',{sessionId:session.sessionId,cartId:c.cartId,expectedRevision:c.revision,expectedTotalWon:c.totalWon,fulfillment:c.fulfillment,handoffId:h.handoffId});
 attempt=await call('POST',`/v1/orders/${order.orderId}/payments`,{method:'TERMINAL_CARD',expectedAmountWon:order.totalWon,terminalId:device.terminalId});
}
const report=(result,more={})=>call('POST',`/v1/orders/${order.orderId}/payments/${attempt.attemptId}/result`,{result,amountWon:order.totalWon,terminalId:device.terminalId,...more});
const COMMANDS={
 tag,
 scan:async text=>{await start();await received(await call('POST','/v1/handoff-codes/claim',{sessionId:session.sessionId,code:text.split('/')[2]}))},
 claim:async h=>{await start();await received(await call('POST',`/v1/handoffs/${h}/claim`,{sessionId:session.sessionId,connectRef:ref.connectRef}))},
 read:()=>report('CARD_READ'),
 pay:()=>report('APPROVED',{terminalTxId:id('tx'),approvalNo:'30012345',approvedAt:new Date().toISOString(),cardName:'체험카드',maskedPan:'1234-56**-****-7890'}),
 decline:()=>report('DECLINED',{declineCode:'51'}),
 /** 앱이 되가져가겠다고 했다. 단말기를 거두고 돌려준다 */
 giveback:()=>call('POST',`/v1/orders/${order.orderId}/payments/${attempt.attemptId}/cancel`,{reason:'HANDOFF_RELEASED'}),
};
for await(const line of readline.createInterface({input:process.stdin})){
 const [name,arg]=line.trim().split(' ');if(!COMMANDS[name]){console.log('모르는 말');continue}
 try{await COMMANDS[name](arg);console.log('됨')}catch(e){console.log('안 됨 '+e.message)}
}
