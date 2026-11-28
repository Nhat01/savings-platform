-- V12: nhật ký thao tác admin (bất biến) và khóa lạc quan cho sản phẩm.
ALTER TABLE savings_products ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

CREATE TABLE admin_audit_logs (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    admin_user_id BIGINT       NOT NULL REFERENCES users (id),
    action        VARCHAR(40)  NOT NULL,
    target_type   VARCHAR(30)  NOT NULL,
    target_key    VARCHAR(100) NOT NULL,
    old_value     TEXT,                      -- JSON, NULL khi là thao tác tạo mới
    new_value     TEXT,                      -- JSON
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX ix_admin_audit_target ON admin_audit_logs (target_key, id);
CREATE INDEX ix_admin_audit_action ON admin_audit_logs (action, id);
CREATE INDEX ix_admin_audit_admin  ON admin_audit_logs (admin_user_id, id);

-- R86: nhật ký chỉ ghi thêm, cấm UPDATE/DELETE ngay ở tầng database.
CREATE FUNCTION forbid_audit_modification() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'Admin audit log is append-only (R86): % on % is not allowed', TG_OP, TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_admin_audit_logs_immutable
    BEFORE UPDATE OR DELETE ON admin_audit_logs
    FOR EACH ROW EXECUTE FUNCTION forbid_audit_modification();