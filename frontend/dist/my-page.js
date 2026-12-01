const statuses = { PENDING: '처리 중', CONFIRMED: '확정', REJECTED: '거절' };
const date = (value) => new Date(value).toLocaleString('ko-KR');

export function createMyPage({ api, get, element, report, money, customer, productName, openAuth }) {
  let selected = 'orders';
  let orderRequest = 0;
  let detailRequest = 0;
  let notificationRequest = 0;
  let next = null;

  function reset() {
    orderRequest++;
    detailRequest++;
    notificationRequest++;
    next = null;
    ['order-list', 'order-result', 'notification-list'].forEach(id => get(id).replaceChildren());
    get('more-orders').hidden = true;
    select('orders');
  }

  function select(tab) {
    selected = tab;
    get('my-orders').hidden = tab !== 'orders';
    get('notification-list').hidden = tab !== 'notifications';
    get('tab-orders').setAttribute('aria-pressed', String(tab === 'orders'));
    get('tab-notifications').setAttribute('aria-pressed', String(tab === 'notifications'));
  }

  async function listOrders(append = false) {
    if (!customer() || (append && !next)) return;
    const request = ++orderRequest;
    const cursor = append ? '?before=' + next : '';
    get('more-orders').hidden = true;
    if (!append) report('order-list', '주문 내역을 불러오고 있어요.');
    try {
      const { items, nextBefore } = await api('/api/v1/orders' + cursor);
      if (request !== orderRequest) return;
      if (!append) get('order-list').replaceChildren();
      if (!append && !items.length) return report('order-list', '아직 주문 내역이 없어요.');
      for (const order of items) {
        const card = element('button', '', 'product-card');
        card.append(element('span', '주문 #' + order.orderId + ' · ' + statuses[order.status]),
          element('span', order.itemCount + '종 · ' + money(order.totalAmount) + ' · ' + date(order.createdAt)));
        card.addEventListener('click', () => detail(order.orderId));
        get('order-list').append(card);
      }
      next = nextBefore ?? null;
      get('more-orders').hidden = !next;
    } catch (error) {
      if (request !== orderRequest) return;
      if (append) {
        get('order-list').append(element('p', error.message));
        get('more-orders').hidden = false;
      } else report('order-list', error.message);
    }
  }

  async function detail(id) {
    if (!customer()) return;
    const request = ++detailRequest;
    report('order-result', '주문을 확인하고 있어요.');
    try {
      const order = await api('/api/v1/orders/' + id);
      if (request !== detailRequest) return;
      const card = element('article', '', 'result');
      card.append(element('h2', '주문 #' + id), element('p', '상태 ' + statuses[order.status]),
        element('p', date(order.createdAt)));
      const lines = element('ul', '', 'order-lines');
      for (const item of order.items) {
        const name = productName(item.productId);
        lines.append(element('li', (name ? name + ' · ' : '') + '상품 ID ' + item.productId +
          ' · ' + item.quantity + '개 · 주문 당시 단가 ' + money(item.unitPrice)));
      }
      card.append(lines, element('strong', '총액 ' + money(order.totalAmount)));
      get('order-result').replaceChildren(card);
      get('order-result').scrollIntoView({ block: 'nearest' });
    } catch (error) {
      if (request === detailRequest) report('order-result', error.message);
    }
  }

  async function notifications() {
    const request = ++notificationRequest;
    report('notification-list', '알림을 확인하고 있어요.');
    try {
      const { items } = await api('/api/v1/notifications');
      if (request !== notificationRequest) return;
      if (!items.length) return report('notification-list', '아직 알림이 없어요.');
      get('notification-list').replaceChildren(...items.map(item => {
        const card = element('article', '', 'result');
        const button = element('button', '주문 #' + item.orderId + ' 보기', 'outline');
        button.addEventListener('click', () => openOrder(item.orderId));
        card.append(element('p', item.message), element('p', date(item.createdAt)), button);
        return card;
      }));
    } catch (error) {
      if (request === notificationRequest) report('notification-list', error.message);
    }
  }

  function show() {
    const loggedIn = Boolean(customer());
    get('my-guest').hidden = loggedIn;
    get('my-content').hidden = !loggedIn;
    if (loggedIn) {
      if (selected === 'orders') listOrders();
      else notifications();
    }
  }

  function openOrder(id) {
    select('orders');
    if (location.hash !== '#my') location.hash = 'my';
    else show();
    detail(id);
  }

  get('my-login').addEventListener('click', openAuth);
  get('tab-orders').addEventListener('click', () => { select('orders'); show(); });
  get('tab-notifications').addEventListener('click', () => { select('notifications'); show(); });
  get('refresh-my').addEventListener('click', show);
  get('more-orders').addEventListener('click', () => listOrders(true));
  return { reset, select, show, openOrder };
}
