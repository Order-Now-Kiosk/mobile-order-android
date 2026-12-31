/* 계약의 price.mjs · photo.mjs 와 시안의 catalog.js 를 돌려 시험 사례를 만든다.
   node tools/make-cases.mjs <계약 폴더> <catalog.js>  →  core/src/test/resources/{menu,tidy}-cases.json */
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import {pathToFileURL} from 'node:url';

const [contracts, catalogJs] = process.argv.slice(2).map(p => path.resolve(p));
const out = path.resolve(import.meta.dirname, '../core/src/test/resources');
const {priceSelection, optionsKey} = await import(pathToFileURL(path.join(contracts, 'price.mjs')));
const {photoLayers} = await import(pathToFileURL(path.join(contracts, 'photo.mjs')));

/* tidy 안쪽의 lines() 까지 꺼내려고 마지막 줄에 덧붙여 실행한다 */
const window = {};
vm.runInNewContext(fs.readFileSync(catalogJs, 'utf8').replace('window.OrderNow={', 'window.lines=lines;window.OrderNow={'), {window});
const O = window.OrderNow;

/* 넘칠 만큼 많으면 고르게 건너뛰며 뽑는다 */
const sample = (list, n) => list.length <= n ? list : Array.from({length: n}, (_, i) => list[Math.floor(i * list.length / n)]);
const subsets = l => l.reduce((all, x) => [...all, ...all.map(s => [...s, x])], [[]]);

const menu = [];
for (const store of ['coffee', 'burger', 'korean']) {
  const seed = JSON.parse(fs.readFileSync(path.join(contracts, `seed/${store}.json`), 'utf8'));
  for (const item of seed.items) {
    const groups = item.groupIds.map(id => seed.groups.find(g => g.groupId === id));
    let combos = [{}];
    for (const g of groups) {
      const ids = g.options.map(o => o.optionId), choices = g.max > 1 ? subsets(ids) : [[], ...ids.map(i => [i])];
      combos = combos.flatMap(c => choices.map(p => p.length ? {...c, [g.groupId]: p} : c));
    }
    for (const options of sample(combos, 24)) {
      const r = priceSelection(seed, {itemId: item.itemId, options, quantity: 2});
      const src = O.stores[store].all[item.itemId], sel = {...O.defaults(src), ...Object.fromEntries(Object.entries(options).map(([k, v]) => [k, seed.groups.find(g => g.groupId === k).max > 1 ? v : v[0]]))};
      menu.push({
        store, itemId: item.itemId, options,
        ...(r.ok ? {unit: r.unitPriceWon, line: r.lineAmountWon, key: optionsKey(r.options), text: O.describe(src, sel)} : {errors: r.errors.map(e => `${e.field}:${e.code}`)}),
        photos: photoLayers(seed, item.itemId, options).map(p => p.photoId),
      });
    }
  }
}

const TEXTS = [
  '주문하기를 눌러도 아직 돈이 나가지 않아요.', '등록한 카드로 바로 결제돼요. 낸 뒤에는 메뉴를 바꿀 수 없어요.',
  '불이 켜진 곳에 대면 메뉴만 넘어가요. 아직 돈은 나가지 않아요.', '키오스크에 카드가 꽂혀 있어요. 카드를 빼 주세요.',
  '준비되면 휴대폰이 울려요. 화면을 꺼도 괜찮아요.', '취소는 매장 직원에게 말씀해 주세요.', '차갑게 · 큰 컵(그란데) 470 mL',
  '아메리카노 한 잔, 우유 커피 두 잔', '한 번에 20개까지예요. 3개는 못 담았어요', '4,000원을 지금 낼까요?', '알림이 꺼져 있어요. 번호판을 봐 주세요.',
  '돈은 나가지 않았어요. 고른 메뉴는 그대로 있어요.', '다른 걸 드시려면 아래에서 고르세요', '인터넷이 끊겼어요. 다시 이어지면 QR코드가 나와요',
];
const tidy = TEXTS.map(text => ({text, sentences: window.lines(text).out.map(s => s.map(c => c.t))}));

fs.writeFileSync(path.join(out, 'menu-cases.json'), '[\n' + menu.map(m => JSON.stringify(m)).join(',\n') + '\n]\n');
fs.writeFileSync(path.join(out, 'tidy-cases.json'), '[\n' + tidy.map(m => JSON.stringify(m)).join(',\n') + '\n]\n');
console.log(`메뉴 ${menu.length}개, 줄바꿈 ${tidy.length}개`);
