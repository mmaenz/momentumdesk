-- Removes TimescaleDB (no longer used since V17). Runs outside a transaction (V18__drop_timescaledb.sql.conf): while
-- TimescaleDB is loaded, every query of another connection checks the extension's state, so a transaction holding
-- the drop would block Flyway's own second connection, and Flyway would wait for it forever.
DROP EXTENSION IF EXISTS timescaledb;
