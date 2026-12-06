--liquibase formatted sql

--changeset orderservice:3-drop-orders-user-email
ALTER TABLE orders DROP COLUMN user_email;