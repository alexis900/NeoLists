-- Restoring a soft-deleted task is a first-class sync operation.
ALTER TABLE sync_operation_ledger
    DROP CONSTRAINT IF EXISTS sync_operation_ledger_op_type_check;

ALTER TABLE sync_operation_ledger
    ADD CONSTRAINT sync_operation_ledger_op_type_check
    CHECK (op_type IN ('create', 'update', 'delete', 'restore'));
