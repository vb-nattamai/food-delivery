-- IF NOT EXISTS keeps the tables and data of databases that Hibernate created earlier.
CREATE TABLE IF NOT EXISTS orders (
    id                       uuid          NOT NULL PRIMARY KEY,
    customer_id              uuid          NOT NULL,
    restaurant_id            uuid          NOT NULL,
    status                   varchar(255)  NOT NULL CHECK (status IN (
        'PENDING', 'ACCEPTED', 'PREPARING', 'READY_FOR_PICKUP',
        'IN_TRANSIT', 'DELIVERED', 'CANCELLED', 'REFUNDED')),
    total_amount             numeric(10,2) NOT NULL,
    stripe_payment_intent_id varchar(255),
    delivery_address         varchar(255)  NOT NULL,
    created_at               timestamp(6) with time zone,
    updated_at               timestamp(6) with time zone
);

CREATE TABLE IF NOT EXISTS order_items (
    order_id     uuid          NOT NULL REFERENCES orders (id),
    menu_item_id uuid          NOT NULL,
    name         varchar(255)  NOT NULL,
    quantity     integer       NOT NULL,
    unit_price   numeric(10,2) NOT NULL
);
