import { createCart } from './cart.js';
import { createMyPage } from './my-page.js';

const get = (id) => document.getElementById(id);
const money = (value) => new Intl.NumberFormat('ko-KR', {
  style: 'currency', currency: 'KRW', maximumFractionDigits: 0,
}).format(BigInt(value));
const preciseFields = new Set(['customerId', 'productId', 'orderId', 'notificationId',
  'price', 'unitPrice', 'totalAmount', 'nextBefore']);
const products = new Map();
const productPhotos = new Map([
  ['10001', '/images/wireless-mouse.jpg'],
  ['10002', '/images/usb-c-cable.jpg'],
  ['10003', '/images/desk-mat.jpg'],
  ['10004', '/images/steel-tumbler.jpg'],
  ['42001', '/images/ceramic-mug.jpg'],
  ['42002', '/images/canvas-tote.jpg'],
  ['42003', '/images/steel-tumbler.jpg'],
]);
let csrfToken;
let customer = null;
let activeProduct = null;
let detailRequest = 0;

async function refreshSession() {
  const { customerId, csrfToken: current } = await api('/api/v1/auth/session');
  csrfToken = current;
  setCustomer(customerId);
}

async function api(path, body, retry = true) {
  if (body && !csrfToken) await refreshSession();
  const requestedAs = customer;
  const response = await fetch(path, {
    method: body ? 'POST' : 'GET',
    cache: 'no-store',
    headers: body ? { 'Content-Type': 'application/json', 'X-CSRF-TOKEN': csrfToken } : {},
    ...(body && { body }),
  });
  let data;
  try {
    data = JSON.parse(await response.text(), (key, value, source) =>
      preciseFields.has(key) && typeof value === 'number' ? source?.source ?? String(value) : value);
  } catch {
    throw new Error('서비스에 연결할 수 없어요. 잠시 후 다시 시도해 주세요.');
  }
  if (!response.ok) {
    if (body && retry && response.status === 403 && data.code === 'CSRF_INVALID') {
      await refreshSession();
      if (requestedAs && requestedAs !== customer) {
        showPage();
        throw new Error('로그인 상태가 바뀌었어요. 다시 확인해 주세요.');
      }
      return api(path, body, false);
    }
    if (response.status === 401 && data.code === 'UNAUTHORIZED' && requestedAs && requestedAs === customer) {
      setCustomer(null);
      showPage();
    }
    throw Object.assign(new Error(data.message || '요청을 처리하지 못했어요.'),
      { code: data.code, details: data.details });
  }
  return data;
}

function setCustomer(value) {
  const previous = customer;
  customer = typeof value === 'string' && /^\d+$/.test(value) ? value : null;
  get('account').textContent = customer ? '로그아웃' : '로그인';
  if (previous !== customer) {
    myPage.reset();
    cart.changeOwner(previous, customer);
  }
}

function element(tag, text, className) {
  const node = document.createElement(tag);
  node.textContent = text;
  if (className) node.className = className;
  return node;
}

function report(id, message) {
  get(id).replaceChildren(element('p', message));
}

let authMode = 'login';

function setAuthMode(mode) {
  authMode = mode;
  const signup = mode === 'signup';
  const label = signup ? '회원가입' : '로그인';
  const password = get('auth-form').elements.password;
  get('dialog-title').textContent = label;
  get('auth-submit').textContent = label;
  get('switch-auth').textContent = signup ? '로그인으로 돌아가기' : '회원가입';
  get('signup-help').hidden = !signup;
  get('signup-password-help').hidden = !signup;
  password.autocomplete = signup ? 'new-password' : 'current-password';
  if (signup) password.setAttribute('aria-describedby', 'signup-password-help');
  else password.removeAttribute('aria-describedby');
  password.value = '';
  get('auth-status').textContent = '';
}

function openAuth() {
  if (get('auth-dialog').open) return;
  setAuthMode('login');
  get('auth-dialog').showModal();
}

const myPage = createMyPage({
  api, get, element, report, money, customer: () => customer,
  productName: (id) => products.get(id)?.name,
  openAuth,
});
const cart = createCart({
  api, get, element, report, money, customer: () => customer, openAuth,
  openOrder: myPage.openOrder,
});

async function showProduct(id, button, reveal = false) {
  const request = ++detailRequest;
  get('cart-feedback').replaceChildren();
  get('detail').hidden = true;
  get('product-status').textContent = '상품을 확인하고 있어요.';
  try {
    const product = await api('/api/v1/products/' + id);
    if (request !== detailRequest) return;
    products.set(id, product);
    activeProduct = product;
    get('product-name').textContent = product.name;
    get('product-description').textContent = product.description;
    get('product-price').textContent = money(product.price);
    get('add-to-cart').reset();
    get('detail').hidden = false;
    if (reveal && window.matchMedia('(max-width: 53rem)').matches) {
      get('detail').scrollIntoView({ block: 'nearest' });
    }
    get('products').querySelectorAll('.product-card').forEach(card => {
      card.setAttribute('aria-pressed', String(card === button));
    });
    get('product-status').textContent = '';
  } catch (error) {
    if (request === detailRequest) get('product-status').textContent = error.message;
  }
}

async function loadProducts() {
  get('product-status').textContent = '상품을 불러오고 있어요.';
  try {
    const { items } = await api('/api/v1/products');
    get('product-status').textContent = items.length ? '' : '판매 중인 상품이 없어요.';
    get('product-count').textContent = items.length + '개';
    for (const item of items) {
      products.set(item.productId, item);
      const button = element('button', '', 'product-card catalog-card');
      button.setAttribute('aria-pressed', 'false');
      const frame = element('span', '', 'product-image');
      const photo = item.imageUrl || productPhotos.get(item.productId);
      if (photo) {
        const image = document.createElement('img');
        image.src = photo;
        image.alt = '';
        image.width = 1024;
        image.height = 1024;
        image.addEventListener('error', () => image.remove(), { once: true });
        frame.append(image);
      }
      const caption = element('span', '', 'product-caption');
      caption.append(element('span', item.name, 'product-title'), element('strong', money(item.price)));
      button.append(frame, caption);
      button.addEventListener('click', () => showProduct(item.productId, button, true));
      get('products').append(button);
    }
    if (items.length) showProduct(items[0].productId, get('products').firstElementChild);
  } catch (error) {
    get('product-status').textContent = error.message;
  }
}

function showPage() {
  const requested = location.hash.slice(1);
  const page = ['cart', 'my'].includes(requested) ? requested : 'products';
  document.querySelectorAll('[data-view]').forEach(view => { view.hidden = view.dataset.view !== page; });
  document.querySelectorAll('[data-page]').forEach(link => {
    if (link.dataset.page === page) link.setAttribute('aria-current', 'page');
    else link.removeAttribute('aria-current');
  });
  if (page === 'cart') cart.show();
  if (page === 'my') myPage.show();
}

get('add-to-cart').addEventListener('submit', (event) => {
  event.preventDefault();
  if (!activeProduct) return;
  const quantity = Number(new FormData(event.currentTarget).get('quantity'));
  try {
    cart.add(activeProduct, quantity);
    report('cart-feedback', activeProduct.name + ' 상품을 장바구니에 담았어요.');
    const link = element('a', '장바구니 보기');
    link.href = '#cart';
    get('cart-feedback').append(link);
  } catch (error) {
    report('cart-feedback', error.message);
  }
});

get('account').addEventListener('click', async () => {
  if (!customer) return openAuth();
  const button = get('account');
  button.disabled = true;
  try {
    await api('/api/v1/auth/logout', '{}');
    csrfToken = undefined;
    setCustomer(null);
    get('cart-feedback').replaceChildren();
    showPage();
  } catch (error) {
    get('account-status').textContent = error.message;
  } finally {
    button.disabled = false;
  }
});
get('close-auth').addEventListener('click', () => get('auth-dialog').close());
get('switch-auth').addEventListener('click', () => {
  setAuthMode(authMode === 'login' ? 'signup' : 'login');
  get('auth-form').elements.email.focus();
});
get('auth-dialog').addEventListener('cancel', (event) => {
  if (get('auth-submit').disabled) event.preventDefault();
});
get('auth-form').addEventListener('submit', async (event) => {
  event.preventDefault();
  const form = event.currentTarget;
  if (get('auth-submit').disabled) return;
  const buttons = ['auth-submit', 'switch-auth', 'close-auth'].map(get);
  const { email, password } = Object.fromEntries(new FormData(form));
  const credentials = JSON.stringify({ email, password });
  const signup = authMode === 'signup';
  if (signup && (password.trim().length === 0 || password.length < 8)) {
    get('auth-status').textContent = '비밀번호를 8자 이상으로 입력해 주세요.';
    form.elements.password.focus();
    return;
  }
  if (signup && new TextEncoder().encode(password).length > 72) {
    get('auth-status').textContent = '비밀번호가 너무 길어요. 72바이트 이하로 입력해 주세요.';
    form.elements.password.focus();
    return;
  }
  buttons.forEach(button => { button.disabled = true; });
  get('auth-status').textContent = signup ? '계정을 만들고 있어요.' : '로그인 중이에요.';
  try {
    if (signup) {
      await api('/api/v1/auth/signup', credentials);
      setAuthMode('login');
      get('auth-status').textContent = '회원가입이 완료됐어요. 비밀번호를 입력해 로그인해 주세요.';
      form.elements.password.focus();
      return;
    }
    const result = await api('/api/v1/auth/login', credentials);
    csrfToken = undefined;
    setCustomer(result.customerId);
    get('account-status').textContent = '';
    get('auth-dialog').close();
    form.reset();
    showPage();
  } catch (error) {
    get('auth-status').textContent = error.message;
  } finally {
    buttons.forEach(button => { button.disabled = false; });
  }
});

sessionStorage.removeItem('shopToken');
get('account').disabled = true;
try {
  await refreshSession();
} catch (error) {
  get('account-status').textContent = error.message;
} finally {
  get('account').disabled = false;
}
const initialPage = location.hash;
if (initialPage === '#orders' || initialPage === '#notifications') {
  history.replaceState(null, '', '#my');
  myPage.select(initialPage === '#orders' ? 'orders' : 'notifications');
}
cart.show();
window.addEventListener('hashchange', showPage);
showPage();
loadProducts();
