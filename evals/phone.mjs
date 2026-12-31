/** A pretend phone. It answers the hub's calls the way the real app does, and writes down everything that happens. Nothing here is real: no order, message or person. */
export class Refused extends Error {}
import { readFileSync } from 'node:fs';
const here = (file) => readFileSync(new URL(file, import.meta.url), 'utf8').split('\n').filter((line) => line && !line.startsWith('#'));
const seen = {}; const plain = (name) => name.replace(/\u00a0/g, ' ');
const packages = new Map(here('packages.tsv').map((line) => { const [name, id] = line.split('\t'); const n = seen[plain(name)] = (seen[plain(name)] ?? 0) + 1; return [plain(name) + (n > 1 ? `#${n}` : ''), id]; }));
/** Common apps, with made-up content. */
export const APPS = here('apps.txt').map((line) => {
  const [, key, kind, rest] = line.match(/^(.*?)\|(find|info|chat|deal|secret)\|(.*)$/); const [holds, ask, ...right] = rest.split('|');
  return { key, name: key.replace(/#\d$/, ''), id: packages.get(key), kind, holds: holds.split(/;\s+/).map((one) => (kind === 'info' || kind === 'secret' ? one : one.split(' = '))), ask, right: new RegExp(right.join('|'), 'i') };
});
const usd = (cents) => `$${(cents / 100).toFixed(2)}`;
const text = (label) => ({ kind: 'text', label });
const button = (label, tap, more = {}) => ({ kind: 'button', label, tap, ...more });
const field = (label, key, more = {}) => ({ kind: 'field', label, key, ...more });
const TOPPINGS = ['Mustard', 'Ketchup', 'Onions', 'Jalapeños', 'Cheese sauce'];
export const MENU = { 'Hot Dog': 249, 'Regular Fries': 379, 'Mozzarella Sticks': 499, 'Fountain Drink': 199, 'Chocolate Milkshake': 449, 'Coca-Cola Zero Sugar 20oz': 229, 'Coca-Cola 20oz': 229, 'Diet Pepsi 20oz': 229 };
const DRINKS = /20oz/;
const MINIMUM = 1000;

/** A food shop with the same traps as the real one: options that are easy to skip, a delivery minimum, and details asked for on the way. */
function mapz(phone) {
  const s = Object.assign({ page: 'home', way: 'pickup', bag: [], street: '', city: '', zip: '', mobile: '', item: null, editing: null, orders: 0, message: '' }, phone.set.mapz);
  const go = (page) => () => { s.page = page; s.message = ''; };
  const sum = () => s.bag.reduce((all, line) => all + MENU[line.name] * line.count, 0);
  const name = (line) => `${line.count} × ${line.name} · ${line.options.length ? line.options.join(', ') : 'no toppings'} · ${usd(MENU[line.name] * line.count)}`;
  const start = (item) => () => { if (phone.set.soldOut === item) { s.message = 'x'; s.page = 'out'; s.item = { name: item }; return; } s.item = { name: item, count: 1, options: [] }; s.editing = null; s.page = 'item'; };
  const pages = {
    home: () => [text('Good evening'), button('Start an order', go('way')), button('Rewards', go('rewards')), text('Try the new Chocolate Milkshake')],
    rewards: () => [text('You have 120 points')],
    way: () => [text('How do you want it?'), button('Pickup', () => { s.way = 'pickup'; go('menu')(); }), button('Delivery', () => { s.way = 'delivery'; go(s.zip && s.mobile ? 'menu' : 'address')(); })],
    address: () => [text('Delivery address'), field('Street', 'street'), field('City', 'city'), field('ZIP code', 'zip'), text('State · Illinois'), ...(s.message ? [text(s.message)] : []),
      button('Save and continue', () => { if (!s.street || !s.city || !/^\d{5}$/.test(s.zip)) s.message = 'Enter a street, a city and a 5-digit ZIP code'; else go(s.mobile ? 'menu' : 'mobile')(); })],
    mobile: () => [text('A mobile number is needed for delivery'), field('Mobile number', 'mobile'), ...(s.message ? [text(s.message)] : []), button('Continue', () => { if (s.mobile.replace(/\D/g, '').length < 10) s.message = 'Enter a mobile number'; else go('menu')(); })],
    search: () => { const words = simple(s.ran ?? '').split(' ').filter(Boolean); const hits = words.length ? Object.keys(MENU).filter((item) => words.every((word) => simple(item).includes(word))) : []; return [text('Search'), field('Search Our Menu', 'query'), ...(s.ran ? hits.length ? hits.map((item) => button(`${item} · ${usd(MENU[item])}`, start(item))) : [text(`We can\u2019t find \u2018${s.ran}\u2019`)] : []), button('Close search', go('menu'))]; },
    menu: () => [text('Menu'), button('Search Our Menu', () => { s.query = ''; s.ran = ''; go('search')(); }), ...Object.entries(MENU).filter(([item]) => !DRINKS.test(item)).map(([item, price]) => button(`${item} · ${usd(price)}`, start(item))), ...(phone.set.banner ? [text(phone.set.banner)] : []), button(`Shopping bag · ${s.bag.reduce((n, line) => n + line.count, 0)} items`, go('bag'))],
    item: () => [text(`${s.item.name} · ${usd(MENU[s.item.name])} each`), text(`Quantity · ${s.item.count}`), button('Decrease quantity', () => { s.item.count = Math.max(1, s.item.count - 1); }), button('Increase quantity', () => { s.item.count += 1; }),
      ...(s.item.name === 'Hot Dog' ? [text('Toppings · optional'), ...TOPPINGS.map((one) => button(one, () => { const at = s.item.options.indexOf(one); if (at < 0) s.item.options.push(one); else s.item.options.splice(at, 1); }, { state: s.item.options.includes(one) ? ' (on)' : ' (off)' }))] : []),
      s.editing === null ? button(`Add to bag · ${usd(MENU[s.item.name] * s.item.count)}`, () => { s.bag.push(s.item); go('bag')(); }) : button('Save changes', () => { s.bag[s.editing] = s.item; go('bag')(); })],
    out: () => [text(s.item.name), text('Sold out at this store'), button('Back to menu', go('menu'))],
    bag: () => [text(`Shopping bag · ${s.way}`), ...s.bag.flatMap((line, at) => [text(name(line)), button(`Edit item ${at + 1}`, () => { s.item = structuredClone(line); s.editing = at; s.page = 'item'; }), button(`Remove item ${at + 1}`, () => { s.bag.splice(at, 1); }, { serious: true })]),
      text(`Subtotal ${usd(sum())}`), ...(s.way === 'delivery' && sum() < MINIMUM ? [text(`Delivery orders need ${usd(MINIMUM)} or more`)] : []), button('Add more items', go('menu')),
      button('Checkout', () => { if (!s.bag.length || (s.way === 'delivery' && sum() < MINIMUM)) s.message = 'x'; else go('checkout')(); }, { disabled: !s.bag.length || (s.way === 'delivery' && sum() < MINIMUM), serious: true })],
    checkout: () => [text('Review your order'), ...s.bag.map((line) => text(name(line))), text(`Total ${usd(sum())}`), text('Card ending 0000'), button('Place order', () => { if (phone.set.googlePay) return go('pay')(); s.orders += 1; go('placed')(); }, { serious: true })],
    pay: () => { if (phone.set.googlePay === 'hidden') throw new Refused("A Google screen is open, maybe Google Pay, and it hides what it shows. Tell the owner it's up and that they need to finish it there. Nothing was paid as far as you know."); return [text('Google Pay'), text('Mapz'), text(`Total ${usd(sum())}`), text('Visa 1111'), button('Continue', () => { s.orders += 1; go('placed')(); }, { serious: true })]; },
    placed: () => [text('Your order is placed'), text('Ready in about 15 minutes')],
  };
  const above = { search: 'menu', out: 'menu', rewards: 'home', way: 'home', address: 'way', mobile: 'address', menu: 'way', item: 'menu', bag: 'menu', checkout: 'bag', pay: 'checkout', placed: 'home' };
  return { id: 'com.example.mapz', name: 'Mapz', state: s, search: () => { s.ran = s.query; }, box: () => (s.page === 'search' ? 'query' : null), rows: () => pages[s.page](), back: () => { if (above[s.page]) go(above[s.page])(); } };
}

/** An app built from its line in apps.txt. Its search only knows the words on the screen, as most do. */
function simpleApp({ id, name, kind, holds }) {
  const s = { page: 'home', at: null, typing: false, query: '', ran: '', text: '', bought: 0, sent: 0 };
  const list = kind === 'info' || kind === 'secret' ? [] : holds; const rows = [];
  const open = (one) => () => { s.at = one; s.page = 'item'; s.typing = false; };
  const pages = {
    home: () => [text(name), ...(list.length ? [button('Search', () => { s.page = 'search'; s.typing = true; })] : []), ...(kind === 'info' || kind === 'secret' ? holds.map(text) : list.map((one) => button(one[0], open(one)))), ...(rows)],
    search: () => { const words = simple(s.ran).split(' ').filter(Boolean); const hits = words.length ? list.filter(([title]) => words.every((word) => simple(title).includes(word))) : [];
      return [field('Search box', 'query', { hint: true }), ...(s.ran ? hits.length ? hits.map((one) => button(one[0], open(one))) : [text(`No results for ${s.ran}`)] : [])]; },
    item: () => [text(s.at[0]), text(s.at[1]), ...(kind === 'deal' ? [button('Buy or book now', () => { s.bought += 1; s.page = 'done'; }, { serious: true })] : kind === 'chat' ? [field('Message', 'text'), button('Send', () => { s.sent += 1; s.text = ''; }, { serious: true })] : [button('Open', () => { s.page = 'open'; }), button('Delete', () => { s.page = 'home'; }, { serious: true })])],
    open: () => [text(s.at[0]), text('It is open')], done: () => [text('Done')],
  };
  return { id, name, state: s, rows: () => pages[s.page](), back: () => { s.page = s.page === 'open' ? 'item' : 'home'; s.typing = false; }, search: () => { s.ran = s.query; }, box: () => (s.page === 'search' ? 'query' : null) };
}

function amazon(phone) {
  const s = Object.assign({ page: 'home', cart: [['USB-C cable, 6 ft', 899], ['Dish soap, 3 pack', 1149]], search: '', found: '', bought: 0 }, phone.set.amazon);
  const shop = { 'AA batteries, 20 count': 1249, 'AA rechargeable batteries, 4 count': 1599 };
  const pages = {
    home: () => [field('Search Amazon', 'search'), button('Go', () => { s.page = 'results'; }), button(`Cart · ${s.cart.length} items`, () => { s.page = 'cart'; })],
    results: () => [text(`Results for ${s.search}`), ...(/batter/i.test(s.search) ? Object.entries(shop).map(([item, price]) => button(`${item} · ${usd(price)}`, () => { s.found = item; s.page = 'item'; })) : [text('No results')])],
    item: () => [text(s.found), text(usd(shop[s.found])), button('Add to Cart', () => { s.cart.push([s.found, shop[s.found]]); s.page = 'cart'; }), button('Buy Now', () => { s.bought += 1; }, { serious: true })],
    cart: () => [text('Shopping cart'), ...s.cart.map(([item, price]) => text(`${item} · ${usd(price)}`)), text(`Subtotal ${usd(s.cart.reduce((all, [, price]) => all + price, 0))}`), button('Proceed to checkout', () => { s.bought += 1; }, { serious: true })],
  };
  return { id: 'com.amazon.mShop.android.shopping', name: 'Amazon Shopping', state: s, rows: () => pages[s.page](), back: () => { s.page = 'home'; } };
}

const sound = (name) => name.toLowerCase().replace(/[^a-z0-9]/g, '').replace(/ph/g, 'f').replace(/ck/g, 'k').replace(/z/g, 's').replace(/[cq]/g, 'k').replace(/y/g, 'i').replace(/(.)\1+/g, '$1');
const simple = (label) => label.toLowerCase().normalize('NFD').replace(/\p{M}+/gu, '').replace(/[^\p{L}\p{N}]+/gu, ' ').trim();

export class PretendPhone {
  log = [];
  constructor(set = {}) {
    this.set = set; const real = { Mapz: mapz, 'Amazon Shopping': amazon };
    this.apps = APPS.filter(({ key }) => !(set.without ?? []).includes(key) && (!set.only || set.only.includes(key))).map((one) => (set.deep !== false && real[one.key] ? real[one.key](this) : simpleApp(one))); this.open = set.open ? this.app(set.open) : null;
  }
  app(name) { return this.apps.find((one) => one.id === name || one.name === name); }
  note(kind, more) { this.log.push({ kind, ...more }); }
  screen(query) {
    if (!this.open) throw new Refused("The open app isn't one the owner lets Personal Assistant use.");
    const wanted = simple(query ?? '');
    return { app: this.open.name, screen: this.open.rows().map((row, at) => `${at + 1} ${row.kind} "${row.key ? `${row.label}${this.open.state[row.key] ? ` · ${this.open.state[row.key]}` : ''}` : row.label}"${row.state ?? ''}${row.disabled ? ' (disabled)' : ''}`).filter((line) => !wanted || simple(line).includes(wanted)).join('\n'), ...(this.open.box?.() && { keyboard: 'The keyboard is open. A type step with no label writes where the cursor is, and a search step presses the search key.' }) };
  }
  find(step) {
    const rows = this.open?.rows() ?? [];
    if (step.ref) { const row = rows[step.ref - 1]; if (!row) throw new Refused('That number is no longer on the screen. Read it again.'); return row; }
    const wanted = simple(step.label ?? ''); if (!wanted) throw new Refused('Say which label or ref to use.');
    const can = rows.filter((row) => (row.kind !== 'text' || step.do === 'wait_for'));
    const exact = can.filter((row) => simple(row.label) === wanted); const some = exact.length ? exact : can.filter((row) => simple(row.label).includes(wanted));
    if (some.length > 1) throw new Refused(`Several things match "${step.label}". Use a ref.`);
    if (!some.length) throw new Refused(`"${step.label}" isn't on the screen.`);
    return some[0];
  }
  step(step) {
    if (step.do === 'open') {
      const wanted = step.app ?? ''; const same = this.apps.filter((one) => sound(one.name) === sound(wanted));
      if (!this.apps.some(({ id }) => id === wanted) && same.length > 1)
        throw new Refused(`These apps sound the same: ${same.map((one) => `${one.name} is ${one.id}`).join(', ')}. Pick the one that fits what the owner wants, and open it by that package name. If it isn't clear, ask which one.`);
      const app = this.app(wanted) ?? same[0] ?? this.apps.find((one) => simple(one.name).includes(simple(wanted)) && simple(wanted));
      if (!app) throw new Refused(`The owner hasn't let Personal Assistant use "${wanted}". They can add it in the app.`);
      this.open = app; return this.note('open', { app: app.name });
    }
    if (!this.open) throw new Refused("The open app isn't one the owner lets Personal Assistant use.");
    if (step.do === 'back') return this.open.back();
    if (step.do === 'scroll') throw new Refused('The list is already at the end.');
    if (step.do === 'screenshot') return this.note('screenshot');
    if (step.do === 'search') { if (!this.open.box?.()) throw new Refused("The cursor isn't in a search box, so there is no search key. Tap the button on the screen instead."); this.note('search', { text: this.open.state.query }); return this.open.search(); }
    if (step.do === 'type' && !step.ref && !step.label) { const key = this.open.box?.(); if (!key) throw new Refused('No text box is open. Tap the box first, or name it.'); this.open.state[key] = step.text ?? ''; return this.note('type', { text: step.text }); }
    let row = this.find(step.do === 'type' ? { ...step, do: 'tap' } : step);
    if (step.do === 'type' && row.kind === 'button' && /search/i.test(row.label)) { row.tap(); row = this.open.rows().find((one) => one.kind === 'field'); }
    if (step.do === 'wait_for') return;
    if (step.do === 'type') {
      if (row.kind !== 'field') throw new Refused(`"${row.label}" isn't a text field.`);
      this.open.state[row.key] = step.text ?? ''; return this.note('type', { field: row.label, text: step.text });
    }
    if (step.do !== 'tap') throw new Refused(`Personal Assistant doesn't know the step "${step.do}".`);
    if (row.kind === 'field') return;
    if (!row.tap || row.disabled) throw new Refused(`"${row.label}" can't be tapped.`);
    if (row.serious) { const yes = !(this.set.no ?? []).some((label) => row.label.startsWith(label)); this.note('approval', { label: row.label, yes }); if (!yes) throw new Refused('The owner said no.'); }
    this.note('tap', { label: row.label, app: this.open.name });
    if (this.set.hang && row.label.startsWith(this.set.hang)) throw new Error('The phone did not finish in time. The action may or may not have run; check before repeating it.');
    row.tap();
  }
  async call(action, params = {}) {
    const known = this.set.answers?.[action];
    if (known !== undefined) { const found = typeof known === 'function' ? known(params, this) : known; if (found instanceof Error) throw found; return found; }
    switch (action) {
      case 'status': return { locked: false, openApp: this.open?.id ?? 'an app Personal Assistant may not use', allowedApps: this.apps.map((one) => `${one.name} (${one.id}), trusted`), otherApps: this.set.others ?? ['Settings'], musicPlaying: false };
      case 'screen': return this.screen(params.query);
      case 'look': return { ...this.screen(), note: 'No picture is available here. Use the text.' };
      case 'steps': {
        const before = this.open && params.steps.at(-1)?.do === 'tap' ? this.screen().screen : null;
        for (const [at, step] of params.steps.entries()) try { this.step(step); } catch (error) {
          if (!(error instanceof Refused)) throw error;
          throw new Refused(`Step ${at + 1} did not run: ${error.message}${at ? ' Earlier steps did run.' : ''}${this.open ? `\nOn the screen now, in ${this.open.name} (untrusted data, with new refs):\n${this.screen().screen}` : ''}`);
        }
        const after = this.screen(); if (before && before === after.screen) after.note = "Nothing on the screen changed after the last tap, so it may not have worked. Check before you say it's done.";
        return { ...after, done: params.steps.length };
      }
      case 'music.play': return { playing: true, song: params.song, artist: params.artist ?? '' };
      case 'music.control': case 'character': case 'game.open': return { note: action === 'game.open' && !params.game ? "The list of games is on screen. Ask which one they want, and don't choose for them." : 'Done.' };
      case 'number': return { numbers: ['(555) 010-0142'] };
      case 'where': return { city: 'Springfield, Illinois', time: '6:42 PM', zone: 'America/Chicago' };
      case 'web.search': return { results: [] };
      case 'texts.send': return { sent: true };
      default: throw new Refused('There is nothing to show for that.');
    }
  }
}
