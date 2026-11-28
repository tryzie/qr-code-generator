# Database Patterns — PostgreSQL / Percona

## Connection Setup

Uses a custom **Sling Ring** connection pool (configured in conf.xml). Key parameters:

```xml
<SLING_RING>
  <INITIAL_POOL_SIZE VALUE="10"/>
  <MAXIMUM_POOL_SIZE VALUE="20"/>
  <EXTRA_CONNS_SIZE VALUE="5"/>
  <FIND_FREE_CONN_AFTER TIME_UNIT="MILLISECONDS" VALUE="1500"/>
  <DOWNSIZE_AFTER TIME_UNIT="MINUTES" VALUE="2"/>
  <PING_AFTER TIME_UNIT="MINUTES" VALUE="60"/>
</SLING_RING>
```

JDBC URL pattern:
```
jdbc:postgresql://<HOST>:<PORT>/<DATABASE_NAME>
```

---

## Table Naming & Structure Rules

| Rule | Value |
|------|-------|
| Table prefix | `like_` |
| Primary key | `id BIGSERIAL PRIMARY KEY` |
| Audit columns | `date_created TIMESTAMP NOT NULL DEFAULT NOW()`, `date_updated TIMESTAMP NOT NULL DEFAULT NOW()` |
| Money columns | `NUMERIC(15, 2)` |
| Phone numbers | `BIGINT` (stored as raw long) |
| Status/codes | `VARCHAR(20)–50)` with a CHECK or backed by an enum constant |
| FK naming | `fk_<child_table>_<parent_table>` |
| Index naming | `idx_<table>_<column>` |

---

## Full Table Template

```sql
-- ============================================================
--  like_<entity>
-- ============================================================
CREATE TABLE like_<entity> (
    id              BIGSERIAL       PRIMARY KEY,
    -- domain columns
    member_id       BIGINT          NOT NULL,
    reference_no    VARCHAR(50)     NOT NULL UNIQUE,
    amount          NUMERIC(15, 2)  NOT NULL DEFAULT 0,
    status          VARCHAR(20)     NOT NULL DEFAULT 'PENDING',
    description     TEXT,
    -- audit
    date_created    TIMESTAMP       NOT NULL DEFAULT NOW(),
    date_updated    TIMESTAMP       NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_<entity>_member
        FOREIGN KEY (member_id) REFERENCES like_members(id)
);

CREATE INDEX idx_<entity>_member_id  ON like_<entity>(member_id);
CREATE INDEX idx_<entity>_status     ON like_<entity>(status);
CREATE INDEX idx_<entity>_ref_no     ON like_<entity>(reference_no);

-- Auto-update date_updated on row change
CREATE OR REPLACE FUNCTION fn_set_date_updated()
RETURNS TRIGGER AS $$
BEGIN
    NEW.date_updated = NOW();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_<entity>_date_updated
BEFORE UPDATE ON like_<entity>
FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();
```

---

## Common Tables (Unison SACCO)

- `like_members` — SACCO members (id, national_id, phone_no, email, status, …)
- `like_accounts` — Member accounts (id, member_id, account_no, account_name, account_type, balance, …)
- `like_transactions` — Transaction log (id, account_id, trans_type, amount, reference_no, status, …)
- `like_ussd_sessions` — Session tracking (id, session_id, mobile_no, menu_state, …)
- `like_email_logs` — Email delivery log (id, member_id, recipient, subject, status, …)

---

## Java DB Access Pattern

```java
// Get connection from pool
try (Connection conn = SlingRing.getConnection();
     PreparedStatement ps = conn.prepareStatement(
         "SELECT * FROM like_members WHERE id = ?")) {

    ps.setLong(1, memberId);
    ResultSet rs = ps.executeQuery();

    if (rs.next()) {
        // map to model
    }
} catch (SQLException e) {
    AppLogger.error("DB error: " + e.getMessage());
    // wrap in TransactionWrapper with error
}
```

Always return results wrapped in `TransactionWrapper<FlexicoreHashMap>`:

```java
TransactionWrapper<FlexicoreHashMap> wrapper = new TransactionWrapper<>();
FlexicoreHashMap record = new FlexicoreHashMap();
record.put("member_id", rs.getLong("id"));
record.put("national_id", rs.getString("national_id"));
wrapper.addRecord(record);
return wrapper;
```
