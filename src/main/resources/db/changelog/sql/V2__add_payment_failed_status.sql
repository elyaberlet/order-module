--liquibase formatted sql

--changeset orderservice:2-add-payment-failed-status

ALTER TABLE orders
    DROP CONSTRAINT chk_orders_status;

ALTER TABLE orders
    ADD CONSTRAINT chk_orders_status
    CHECK (status IN ('CREATED', 'PAID', 'PAYMENT_FAILED', 'SHIPPED'));
