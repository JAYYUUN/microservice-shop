const maximumQuantity = 2147483647;
const maximumItems = 50;
const storageKey = (owner) => 'shopCart:' + (owner ?? 'guest');
const empty = () => ({ items: [], checkoutKey: null });

function readCart(owner) {
  try {
    const cart = JSON.parse(localStorage.getItem(storageKey(owner)));
    if (Array.isArray(cart?.items) && cart.items.every(item => /^\d+$/.test(item.productId) &&
        /^\d+$/.test(item.price) && Number.isInteger(item.quantity) && item.quantity > 0)) return cart;
  } catch {
    // An unavailable or invalid local entry is treated as empty.
  }
  return empty();
}

export function createCart({ api, get, element, report, money, customer, openAuth, openOrder }) {
  let state = readCart(null);
  let review = false;
  let busy = false;

  function persist(owner = customer()) {
    localStorage.setItem(storageKey(owner), JSON.stringify(state));
  }

  function storeItems(items) {
    state = { items, checkoutKey: null };
    persist();
    review = false;
    get('checkout-result').replaceChildren();
    show();
  }

  function changeOwner(previous, owner) {
    const guest = previous === null && owner ? state.items : [];
    state = readCart(owner);
    review = false;
    get('checkout-result').replaceChildren();
    if (guest.length) {
      const byId = new Map(state.items.map(item => [item.productId, item]));
      const remaining = [];
      for (const item of guest) {
        const current = byId.get(item.productId);
        const full = !current && byId.size === maximumItems;
        if (full || (current && current.quantity + item.quantity > maximumQuantity)) {
          remaining.push(item);
        } else {
          byId.set(item.productId, { ...item, quantity: item.quantity + (current?.quantity ?? 0) });
        }
      }
      if (remaining.length < guest.length) {
        state = { items: [...byId.values()], checkoutKey: null };
        persist();
        localStorage.setItem(storageKey(null), JSON.stringify({ items: remaining, checkoutKey: null }));
      }
      if (remaining.length) report('checkout-result', '장바구니 한도를 넘은 상품은 비회원 장바구니에 남아 있어요.');
    }
    show();
  }

  function add(product, quantity) {
    if (busy) throw new Error('진행 중인 주문 작업을 마친 뒤 상품을 담아 주세요.');
    const current = state.items.find(item => item.productId === product.productId);
    if (!current && state.items.length >= maximumItems) throw new Error('장바구니에는 상품을 50종까지 담을 수 있어요.');
    const sum = quantity + (current?.quantity ?? 0);
    if (!Number.isInteger(sum) || sum < 1 || sum > maximumQuantity) throw new Error('상품 수량을 확인해 주세요.');
    const item = { productId: product.productId, name: product.name, price: product.price, quantity: sum };
    storeItems(current ? state.items.map(line => line === current ? item : line) : [...state.items, item]);
  }

  function renderItem(item) {
    const card = element('article', '', 'panel cart-item');
    const details = element('div', '');
    details.append(element('h2', item.name), element('p', '단가 ' + money(item.price)),
      element('strong', money(BigInt(item.price) * BigInt(item.quantity))));
    const actions = element('div', '', 'cart-actions');
    const label = element('label', '수량');
    const input = document.createElement('input');
    Object.assign(input, { type: 'number', min: '1', max: String(maximumQuantity), value: item.quantity, disabled: busy });
    input.setAttribute('aria-label', item.name + ' 수량');
    input.addEventListener('change', () => {
      const quantity = input.valueAsNumber;
      if (!Number.isInteger(quantity) || quantity < 1 || quantity > maximumQuantity) {
        input.value = item.quantity;
        return;
      }
      if (quantity !== item.quantity) storeItems(state.items.map(line => line === item ? { ...line, quantity } : line));
    });
    label.append(input);
    const remove = element('button', '삭제', 'outline');
    remove.disabled = busy;
    remove.setAttribute('aria-label', item.name + ' 삭제');
    remove.addEventListener('click', () => storeItems(state.items.filter(line => line !== item)));
    actions.append(label, remove);
    card.append(details, actions);
    return card;
  }

  function show() {
    const { items } = state;
    get('cart-count').textContent = items.length ? '(' + items.length + ')' : '';
    get('cart-summary').hidden = !items.length;
    get('review-cart').hidden = review;
    get('checkout-review').hidden = !review || !items.length;
    get('review-cart').disabled = busy;
    get('checkout').disabled = busy;
    get('cancel-review').disabled = busy;
    if (!items.length) report('cart-items', '장바구니가 비어 있어요.');
    else get('cart-items').replaceChildren(...items.map(renderItem));
    const total = items.reduce((sum, item) => sum + BigInt(item.price) * BigInt(item.quantity), 0n);
    get('cart-total').textContent = money(total);
    if (review) get('checkout-items').replaceChildren(...items.map(
      item => element('p', item.name + ' · ' + item.quantity + '개')));
  }

  get('review-cart').addEventListener('click', async () => {
    if (!customer()) {
      report('checkout-result', '로그인하면 주문을 계속할 수 있어요.');
      return openAuth();
    }
    const owner = customer();
    const current = state;
    get('checkout-result').replaceChildren();
    busy = true;
    show();
    try {
      const items = await Promise.all(current.items.map(async item => {
        const latest = await api('/api/v1/products/' + item.productId);
        return { ...item, name: latest.name, price: latest.price };
      }));
      if (owner !== customer() || current !== state) return;
      const changed = items.some((item, index) => item.price !== current.items[index].price);
      state = { ...current, items };
      persist();
      review = true;
      if (changed) report('checkout-result', '현재 판매가로 예상 총액을 다시 계산했어요.');
    } catch (error) {
      if (owner === customer()) report('checkout-result', error.message);
    } finally {
      busy = false;
      show();
    }
  });

  get('cancel-review').addEventListener('click', () => { review = false; show(); });
  get('checkout').addEventListener('click', async () => {
    const owner = customer();
    if (!owner) return openAuth();
    if (busy || !review || !state.items.length) return;
    busy = true;
    show();
    let result;
    try {
      state.checkoutKey ??= crypto.randomUUID();
      persist();
      const lines = state.items.map(item => '{"productId":' + item.productId + ',"quantity":' + item.quantity + '}');
      const body = '{"checkoutKey":' + JSON.stringify(state.checkoutKey) + ',"items":[' + lines.join(',') + ']}';
      result = await api('/api/v1/orders', body);
    } catch (error) {
      if (owner !== customer()) return;
      if (error.code === 'INSUFFICIENT_STOCK' || error.code === 'CHECKOUT_REQUEST_MISMATCH') {
        state.checkoutKey = null;
        persist();
      }
      report('checkout-result', error.message);
      if (error.details?.orderId) appendOrderButton(error.details.orderId);
    } finally {
      busy = false;
      show();
    }
    if (!result) return;
    if (owner === customer()) {
      storeItems([]);
      report('checkout-result', result.status === 'CONFIRMED' ?
        '주문이 확정됐어요. 총액 ' + money(result.totalAmount) : '주문을 접수했어요. 재고를 확인 중이에요.');
      appendOrderButton(result.orderId);
    } else {
      localStorage.setItem(storageKey(owner), JSON.stringify(empty()));
    }
  });

  function appendOrderButton(id) {
    const button = element('button', '마이페이지에서 주문 보기', 'outline');
    button.addEventListener('click', () => openOrder(id));
    get('checkout-result').append(button);
  }

  return { add, changeOwner, show };
}
