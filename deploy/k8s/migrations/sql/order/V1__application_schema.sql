-- Kubernetes baseline: clean databases only. Existing databases require an audited baseline.
CREATE SEQUENCE customer_order_seq START WITH 1 INCREMENT BY 1;
CREATE SEQUENCE customer_order_line_seq START WITH 1 INCREMENT BY 1;
CREATE SEQUENCE order_daily_sales_seq START WITH 1 INCREMENT BY 50;

CREATE TABLE customer_order (
    id integer PRIMARY KEY,
    reference varchar(255) NOT NULL UNIQUE,
    total_amount numeric(38,2),
    payment_method varchar(255),
    customer_id varchar(255),
    customer_firstname varchar(255),
    customer_lastname varchar(255),
    customer_email varchar(255),
    saga_status varchar(255),
    claim_owner varchar(255),
    claim_expires_at timestamp(6),
    created_date timestamp(6) NOT NULL,
    last_modified_date timestamp(6)
);
CREATE INDEX idx_order_saga_claim ON customer_order (saga_status, claim_expires_at, id);
CREATE TABLE customer_order_line (
    id integer PRIMARY KEY,
    order_id integer NOT NULL REFERENCES customer_order(id),
    product_id integer NOT NULL,
    quantity double precision NOT NULL
);
CREATE INDEX idx_order_line_order ON customer_order_line(order_id);
CREATE TABLE order_daily_sales (
    id bigint PRIMARY KEY,
    sales_date date NOT NULL,
    payment_method varchar(255) NOT NULL,
    order_count bigint NOT NULL,
    total_amount numeric(19,2) NOT NULL,
    generated_at timestamp(6) NOT NULL,
    UNIQUE (sales_date, payment_method)
);
