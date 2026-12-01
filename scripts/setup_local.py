from pathlib import Path
from secrets import token_hex

root = Path(__file__).resolve().parents[1]
settings = (
    'DB_AUTH_PASSWORD', 'DB_PRODUCT_PASSWORD', 'DB_INVENTORY_PASSWORD',
    'DB_ORDER_PASSWORD', 'DB_NOTIFICATION_PASSWORD', 'ORDER_INTERNAL_TOKEN',
    'KAFKA_ADMIN_PASSWORD', 'KAFKA_ORDER_PASSWORD', 'KAFKA_NOTIFICATION_PASSWORD',
)

try:
    with (root / '.env').open('x', encoding='utf-8') as config:
        for name in settings:
            config.write(f'{name}={token_hex(24)}\n')
    print('Created .env for local Docker Compose.')
except FileExistsError:
    print('Using the existing .env.')
