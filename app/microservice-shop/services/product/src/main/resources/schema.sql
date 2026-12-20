CREATE TABLE IF NOT EXISTS products (
    product_id BIGINT PRIMARY KEY,
    name VARCHAR(200) NOT NULL,
    description TEXT NOT NULL,
    price BIGINT NOT NULL CHECK (price >= 0),
    sale_status VARCHAR(16) NOT NULL CHECK (sale_status IN ('ON_SALE', 'OFF_SALE')),
    created_at TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE SEQUENCE IF NOT EXISTS catalog_product_id_seq START WITH 1000000000000;
ALTER TABLE products ADD COLUMN IF NOT EXISTS image_key TEXT;
ALTER TABLE products ADD COLUMN IF NOT EXISTS registration_id UUID;
ALTER TABLE products ADD COLUMN IF NOT EXISTS registration_fingerprint TEXT;
ALTER TABLE products ADD COLUMN IF NOT EXISTS registered_by BIGINT;
CREATE UNIQUE INDEX IF NOT EXISTS products_registration_id ON products (registration_id);

ALTER TABLE products ADD COLUMN IF NOT EXISTS registration_complete BOOLEAN;
UPDATE products SET registration_complete = (registration_id IS NULL OR sale_status = 'ON_SALE')
WHERE registration_complete IS NULL;
ALTER TABLE products ALTER COLUMN registration_complete SET DEFAULT TRUE;
ALTER TABLE products ALTER COLUMN registration_complete SET NOT NULL;
