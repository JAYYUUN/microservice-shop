import json
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from uuid import uuid4

ROOT = Path(__file__).resolve().parents[1]
PORTS = {'auth': 18081, 'product': 18082, 'order': 18083, 'notification': 18084, 'inventory': 18085}


def compose(*args, input_text=None):
    result = subprocess.run(
        ['docker', 'compose', *args], cwd=ROOT, input=None if input_text is None else input_text.encode(), capture_output=True, timeout=90,
    )
    if result.returncode:
        raise RuntimeError(result.stderr.decode(errors="replace"))
    return result.stdout.decode().strip()


def sql(service, statement):
    return compose('exec', '-T', service + '-db', 'psql', '-U', 'shop', '-d', 'shop',
                   '-v', 'ON_ERROR_STOP=1', '-Atqc', statement)


def api(service, path, status=200, data=None, token=None, method='GET', internal=None):
    headers = {'Content-Type': 'application/json'}
    if token is not None:
        headers['Authorization'] = f'Bearer {token}'
    if internal is not None:
        headers['X-Internal-Token'] = internal
    request = Request(f'http://127.0.0.1:{PORTS[service]}{path}',
                      None if data is None else json.dumps(data).encode(), headers, method=method)
    try:
        response = urlopen(request, timeout=12)
    except HTTPError as error:
        response = error
    with response:
        body = json.load(response)
        if status is not None:
            assert response.code == status, (method, path, response.code, body)
        return response.code, body, response.headers


def wait_for(description, check, timeout=120):
    until = time.monotonic() + timeout
    last_error = None
    while time.monotonic() < until:
        try:
            if value := check():
                return value
        except (URLError, ConnectionError, TimeoutError, AssertionError) as error:
            last_error = error
        time.sleep(0.5)
    raise AssertionError(f'Timed out waiting for {description}: {last_error}')


def healthy(service):
    return wait_for(service, lambda: api(service, '/actuator/health')[1]['status'] == 'UP')


def seed(product, quantity, sale='ON_SALE'):
    sql('product', f"""
        INSERT INTO products(product_id,name,description,price,sale_status)
        VALUES ({product}, 'Mug', '350 mL', 15000, '{sale}')
        """)
    sql('inventory', f'INSERT INTO inventory(product_id,available_quantity) VALUES ({product}, {quantity})')


def order(product, quantity, token, status):
    return api('order', '/api/v1/orders', status, {'productId': product, 'quantity': quantity}, token, 'POST')


def fetch_order(order_id, token):
    return api('order', f'/api/v1/orders/{order_id}', token=token)[1]


def stock(product):
    return int(sql('inventory', f'SELECT available_quantity FROM inventory WHERE product_id = {product}'))


def notification_items(token):
    return api('notification', '/api/v1/notifications', token=token)[1]['items']


def notified(order_id, token):
    return wait_for(f'notification for order {order_id}',
                    lambda: next((item for item in notification_items(token) if item['orderId'] == order_id), None))


def verify():
    for service in PORTS:
        healthy(service)
    print('PASS independent health endpoints for all five services', flush=True)

    settings = dict(line.split('=', 1) for line in (ROOT / '.env').read_text().splitlines()
                    if line and not line.startswith('#'))
    internal = settings['ORDER_INTERNAL_TOKEN']
    identifier = uuid4().hex
    credentials = {'email': f'{identifier}@example.com', 'password': 'Example-Password-42'}
    other_credentials = {**credentials, 'email': f'{identifier}-other@example.com'}
    signup = lambda: api('auth', '/api/v1/auth/signup', None, credentials, method='POST')
    with ThreadPoolExecutor(2) as pool:
        attempts = list(pool.map(lambda _: signup(), range(2)))
    assert sorted(result[0] for result in attempts) == [201, 409], attempts
    customer = next(body['customerId'] for status, body, _ in attempts if status == 201)
    assert next(body['code'] for status, body, _ in attempts if status == 409) == 'EMAIL_ALREADY_REGISTERED'
    api('auth', '/api/v1/auth/signup', 201, other_credentials, method='POST')
    api('auth', '/api/v1/auth/signup', 400, {**credentials, 'password': 'short'}, method='POST')
    assert api('auth', '/api/v1/auth/login', 401, {**credentials, 'password': 'wrong'}, method='POST')[1]['code'] == 'INVALID_CREDENTIALS'
    token = api('auth', '/api/v1/auth/login', data=credentials, method='POST')[1]['accessToken']
    other = api('auth', '/api/v1/auth/login', data=other_credentials, method='POST')[1]['accessToken']
    assert notification_items(token) == []
    api('notification', '/api/v1/notifications', 401, token='invalid')
    print('PASS concurrent signup, login, JWT and empty notifications', flush=True)

    product = time.time_ns()
    seed(product, 10)
    seed(product + 1, 10, 'OFF_SALE')
    seed(product + 2, 1)
    ids = {item['productId'] for item in api('product', '/api/v1/products')[1]['items']}
    assert product in ids and product + 1 not in ids
    assert api('product', f'/api/v1/products/{product}')[1]['price'] == 15000
    api('product', f'/api/v1/products/{product + 1}', 404)
    price_path = f'/internal/v1/products/{product}/price'
    api('product', price_path, 403)
    assert api('product', price_path, internal=internal)[1]['unitPrice'] == 15000
    api('product', f'/internal/v1/products/{product + 1}/price', 409, internal=internal)
    api('product', f'/internal/v1/products/{product + 99}/price', 404, internal=internal)
    print('PASS product visibility and internal price authorization', flush=True)

    order(product, 1, None, 401)
    order(product, 1, 'invalid', 401)
    order(product, 0, token, 400)
    order(product, 1.5, token, 400)
    assert order(product + 1, 1, token, 409)[1]['code'] == 'PRODUCT_NOT_ORDERABLE'
    _, confirmed, headers = order(product, 2, token, 201)
    order_id = confirmed['orderId']
    assert confirmed['totalAmount'] == 30000
    assert headers['Location'] == f'/api/v1/orders/{order_id}'
    assert stock(product) == 8
    assert sql('order', f'SELECT customer_id FROM orders WHERE order_id = {order_id}') == str(customer)
    assert notified(order_id, token)['message'].startswith(str(order_id))
    assert notification_items(other) == []
    api('order', f'/api/v1/orders/{order_id}', 404, token=other)
    sql('product', f'UPDATE products SET price = 17000 WHERE product_id = {product}')
    assert fetch_order(order_id, token)['totalAmount'] == 30000
    assert order(product, 1, token, 201)[1]['totalAmount'] == 17000
    print('PASS order creation, captured price, customer isolation and Kafka notification', flush=True)

    body = {'productId': product, 'quantity': 2}
    reservation_path = f'/internal/v1/stock-reservations/{order_id}'
    api('inventory', reservation_path, 403, body, method='PUT')
    before = stock(product)
    assert api('inventory', reservation_path, 200, body, method='PUT', internal=internal)[1]['result'] == 'RESERVED'
    assert stock(product) == before
    assert api('inventory', reservation_path, 409, {**body, 'quantity': 3},
               method='PUT', internal=internal)[1]['code'] == 'RESERVATION_REQUEST_MISMATCH'
    with ThreadPoolExecutor(2) as pool:
        attempts = list(pool.map(lambda _: order(product + 2, 1, token, None), range(2)))
    assert sorted(item[0] for item in attempts) == [201, 409], attempts
    rejected = next(item[1] for item in attempts if item[0] == 409)
    rejected_id = rejected['details']['orderId']
    assert rejected['code'] == 'INSUFFICIENT_STOCK' and stock(product + 2) == 0
    assert fetch_order(rejected_id, token)['status'] == 'REJECTED'
    assert sql('order', f'SELECT COUNT(*) FROM order_outbox WHERE order_id = {rejected_id}') == '0'
    print('PASS reservation idempotency, mismatch protection and simultaneous stock contention', flush=True)

    return product, token, internal


if __name__ == '__main__':
    product, token, internal = verify()
    if '--failures' in sys.argv:
        from verify_failures import verify_failures
        verify_failures(product, token, internal)
