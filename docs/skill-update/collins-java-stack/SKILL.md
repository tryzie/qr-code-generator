---
name: "collins-java-stack"
description: "Collins' personal Java development standards for Unison SACCO and related projects (mbanking, USSD, StayNai). Use this skill whenever Collins asks to scaffold, generate, review, or refactor Java backend code,  React frontend code, database schemas, or conf.xml configuration. Covers: Undertow server setup,  FlexicoreHashMap/FlexicoreArrayList/TransactionWrapper patterns, USSD menu service structure, PostgreSQL schema with Percona,  React+TypeScript+Vite frontend, conf.xml with AES auto-encryption, and project layout. Always consult  this skill for any Java service, new module, USSD menu case, database table, or React component request,  even when not explicitly mentioned.\n"
---

# Collins' Java Stack — Reference Skill

## Overview

Collins builds financial/SACCO backend services in Java, served by **Undertow**, configured via an **`conf.xml`** that auto-encrypts sensitive fields on first run. The database is **PostgreSQL (Percona)** with a `like_` table naming prefix. Frontends are **React + TypeScript + Vite**. This skill captures all canonical patterns to follow consistently across projects.

---

## 1. Project Layout

```
project-root/
├── src/
│   └── main/
│       └── java/
│           └── com/unison/<module>/
│               ├── Main.java                  # Entry point, Undertow bootstrap
│               ├── config/
│               │   ├── AppConfig.java         # Reads conf.xml, triggers encryption
│               │   └── ConfXMLHandler.java    # XML parse + AES encrypt/decrypt
│               ├── constants/
│               │   └── AppConstants.java      # Enums: USSDDataType, AppTransID, etc.
│               ├── api/
│               │   └── <Module>API.java       # External CBS / payment API calls
│               ├── menus/
│               │   └── <Module>Menus.java     # USSD menu case dispatch
│               ├── services/
│               │   └── <Module>Service.java   # Business logic
│               ├── utils/
│               │   ├── AppUtils.java          # PDF encrypt, base64, phone sanitize
│               │   ├── MBankingUtils.java     # Session/transaction ID generators
│               │   └── Utils.java             # toHashMap, stringToDouble, etc.
│               └── models/
│                   └── <Entity>.java
├── files_storage/
│   ├── templates/                             # HTML email/PDF templates + logo
│   └── logs/
├── conf.xml                                   # Environment config (auto-encrypted)
└── pom.xml
```

---

## 2. conf.xml Pattern

### Structure

```xml
<API xmlns="urn:flexicore.flexicore"
     xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
     xsi:schemaLocation="urn:flexicore.flexicore xsd/conf.schema.xsd">

  <UNDERTOW DISPLAY_ENDPOINTS="YES" IO_THREAD_POOL="20" WORKER_THREAD_POOL="40">
    <PORT REST="9010"/>
    <HOST REST="localhost"/>
    <BASE_PATH PORTAL="/portal" REST="/api/rest"/>
  </UNDERTOW>

  <DB>
    <HOST>localhost</HOST>
    <PORT>5432</PORT>
    <DATABASE_NAME TYPE="CLEARTEXT">my_db</DATABASE_NAME>
    <USERNAME TYPE="CLEARTEXT">postgres</USERNAME>
    <PASSWORD TYPE="CLEARTEXT">secret123</PASSWORD>
    <SHOW_SQL>false</SHOW_SQL>
    <SLING_RING>
      <INITIAL_POOL_SIZE VALUE="10"/>
      <MAXIMUM_POOL_SIZE VALUE="20"/>
      <EXTRA_CONNS_SIZE VALUE="5"/>
      <FIND_FREE_CONN_AFTER TIME_UNIT="MILLISECONDS" VALUE="1500"/>
      <DOWNSIZE_AFTER TIME_UNIT="MINUTES" VALUE="2"/>
      <PING_AFTER TIME_UNIT="MINUTES" VALUE="60"/>
    </SLING_RING>
  </DB>

</API>
```

### Auto-Encryption Rule

- On JAR startup, `ConfXMLHandler` reads every XML element whose `TYPE` attribute is `"CLEARTEXT"`.
- It encrypts the text content with **AES-256 (RSA-wrapped key)** and rewrites the attribute to `TYPE="ENCRYPTED"`.
- On subsequent runs, `TYPE="ENCRYPTED"` fields are decrypted at read time and never re-encrypted.
- **No plaintext credential ever persists after the first run.**

See `references/conf-xml-encryption.md` for the full `ConfXMLHandler` implementation pattern.

---

## 3. Undertow Bootstrap

```java
// Main.java
Undertow server = Undertow.builder()
    .addHttpListener(port, host)
    .setIoThreads(ioThreadPool)
    .setWorkerThreads(workerThreadPool)
    .setHandler(buildRoutingHandler())
    .build();
server.start();
```

Routes are registered in a `RoutingHandler`; each path maps to a handler class that does auth, then delegates to a `*Service`.

---

## 4. Core Data Patterns

Package: `ke.co.skyworld.smp.query_manager.beans`. Full API, null-behaviour table and known quirks: `references/core-beans.md`.

### FlexicoreHashMap

Extends **`LinkedHashMap<String, Object>`** (insertion-ordered). One DB row / JSON object / named-query argument set. Fluent writers, typed readers:

```java
FlexicoreHashMap args = new FlexicoreHashMap()
    .addQueryArgument("member_id", memberId)     // or putValue(...)
    .addQueryArgument("status", "ACTIVE");

map.getStringValue("key")                        // String — NULL if absent/null (not "")
map.getStringValueOrIfNull("key", "")            // null-safe string with fallback
map.getValue("key")                              // <T> T, unchecked generic cast
map.getValueOrIfNull("key", 0)                   // fallback if absent OR null
map.getFlexicoreHashMap("key")                   // nested map (wraps LinkedHashMap)
map.getFlexicoreArrayList("key")                 // nested rows (wraps List<LinkedHashMap>)
map.getDateValue("key", "yyyy-MM-dd")            // default pattern yyyy-MM-dd HH:mm:ss
map.copyFrom(other, "col1", "col2")              // copy listed cols; pass `true` before cols to exclude
```

**Never call `String.valueOf()` on a `FlexicoreHashMap` or `LinkedHashMap`** — use `ObjectMapper.writeValueAsString(map)` or the project's `Utils.toJsonString(map)` for serialization.

### FlexicoreArrayList

Extends `ArrayList<FlexicoreHashMap>` — a result set. `getRecord(i)` (null if empty), `addNewRecord(map)`, `generateSetFromValues(col)` (null-safe), `setCommonFieldAndValue(f, v)`, `copyFrom(List<LinkedHashMap>)` for JSON → rows.

### TransactionWrapper<T>

Uniform envelope for every API/service/DB call (`T` = `FlexicoreHashMap`, `FlexicoreArrayList`, `Boolean`, `PageableWrapper`). **Error/warning flags are set manually** — `addError()` does not flip `hasErrors`:

```java
TransactionWrapper<FlexicoreHashMap> wrapper = new TransactionWrapper<>();
wrapper.setHasErrors(true);
wrapper.addError("Member not found");
wrapper.setStatusCode(404);
return wrapper;
```

Consuming:

```java
TransactionWrapper<FlexicoreHashMap> wrapper = theAPI.someCall(request);
if (wrapper.hasErrors()) {
    String msg = wrapper.getErrors();                  // String, "\n"-joined; getErrorsAsList() for the list
    // — or, when the callee returns a display payload in data —
    FlexicoreHashMap errMap = wrapper.getSingleRecord();
    String display = errMap.getStringValue("display_message");
    // render error to user
    return;
}
FlexicoreHashMap data = wrapper.getSingleRecord();     // throws IllegalStateException if T is not map/list/PageableWrapper
// happy path
```

`getSingleRecord()` handles `FlexicoreHashMap`, `FlexicoreArrayList` (first row) and `PageableWrapper`. `copyFrom(other)` copies flags/errors/warnings/messages/queries but **not** `data`, `statusCode` or `customDataCarrier`. `displayQueriesExecuted()` prints the executed SQL (formatted) for debugging.

### ArrayList construction

Always use the **diamond operator**:

```java
ArrayList<USSDResponseSELECTOption> options = new ArrayList<>();
```

---

## 5. USSD Menu Service Pattern

See `references/ussd-menu-pattern.md` for full detail. Summary:

- Each feature has a `displayMenu_<Feature>()` method.
- The method receives a `USSDRequest` and returns a `USSDResponse`.
- Inside, a `switch` on the **USSD case key** dispatches to sub-blocks.
- Each `case` block follows: **validate → call API → check wrapper → build options list → return response**.
- Session state is stored in `theUSSDRequest.getUSSDData()` keyed by `AppConstants.USSDDataType.<KEY>.name()`.
- **Never store complex objects as session values directly.** Serialize to JSON first (`ObjectMapper.writeValueAsString()`), deserialize back with `Utils.toHashMap()`.
- Prefer **early returns** to flatten nested if/else.
- Thread workers for async API calls: `new Thread(() -> { ... }).start()` — acceptable for USSD; for high-throughput, use a shared `ExecutorService`.

### Canonical case block shape:

```java
case "SOME_STEP": {
    // 1. Pull session data
    String strFoo = theUSSDRequest.getUSSDData().get(AppConstants.USSDDataType.FOO.name());

    // 2. Guard / validate
    if (strFoo == null || strFoo.isBlank()) {
        return theUSSDResponse = theAppMenus.displayMenu_GeneralMessage(
            theUSSDRequest, "Session expired. Please try again.", AppConstants.USSDDataType.END);
    }

    // 3. Call API
    TransactionWrapper<FlexicoreHashMap> wrapper = theAPI.doSomething(request);
    if (wrapper.hasErrors()) {
        FlexicoreHashMap errMap = wrapper.getSingleRecord();
        String strError = errMap.getStringValue("display_message");
        ArrayList<USSDResponseSELECTOption> opts = new ArrayList<>();
        USSDResponseSELECTOption.setUSSDSelectOption(opts, strHeader + "\n" + strError);
        return theUSSDResponse = theAppMenus.displayMenu_GeneralSelectWithHomeAndExit(
            theUSSDRequest, AppConstants.USSDDataType.FEATURE_END, "NO", opts);
    }

    // 4. Happy path
    FlexicoreHashMap payload = wrapper.getSingleRecord().getFlexicoreHashMap("payload");
    String strValue = payload.getStringValue("some_field");

    // 5. Store to session if needed
    // Use ObjectMapper for complex objects, not String.valueOf()
    theUSSDRequest.getUSSDData().put(
        AppConstants.USSDDataType.NEXT_STEP_DATA.name(),
        new ObjectMapper().writeValueAsString(payload));

    // 6. Advance menu
    return theUSSDResponse = theAppMenus.displayMenu_GeneralInput(
        theUSSDRequest, strHeader + "\nEnter amount:", 
        AppConstants.USSDDataType.NEXT_AMOUNT, USSDConstants.USSDInputType.NUMERIC, "NO");
}
```

---

## 6. PostgreSQL / Percona Schema

See `references/database-patterns.md` for full detail. Rules:

- **All tables are prefixed `like_`**: `like_members`, `like_accounts`, `like_transactions`.
- **Every table has**: `date_created TIMESTAMP DEFAULT NOW()` and `date_updated TIMESTAMP DEFAULT NOW()`.
- Use a `BEFORE UPDATE` trigger to auto-update `date_updated`.
- Primary keys: `id BIGSERIAL PRIMARY KEY`.
- Use `VARCHAR` for codes/references, `NUMERIC(15,2)` for money, `BIGINT` for phone numbers.
- Foreign key constraints always named: `fk_<child>_<parent>`.
- Indexes named: `idx_<table>_<column>`.

### Template DDL

```sql
CREATE TABLE like_example (
    id             BIGSERIAL PRIMARY KEY,
    member_id      BIGINT NOT NULL,
    reference_no   VARCHAR(50) NOT NULL UNIQUE,
    amount         NUMERIC(15, 2) NOT NULL DEFAULT 0,
    status         VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    description    TEXT,
    date_created   TIMESTAMP NOT NULL DEFAULT NOW(),
    date_updated   TIMESTAMP NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_example_member FOREIGN KEY (member_id) REFERENCES like_members(id)
);

CREATE INDEX idx_example_member_id ON like_example(member_id);
CREATE INDEX idx_example_status    ON like_example(status);

-- auto-update trigger
CREATE OR REPLACE FUNCTION fn_set_date_updated()
RETURNS TRIGGER AS $$
BEGIN NEW.date_updated = NOW(); RETURN NEW; END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_example_date_updated
BEFORE UPDATE ON like_example
FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();
```

---

## 7. Transactional Alert Email (PDF Receipt)

Key pattern for sending encrypted PDF receipts:

1. Load `files_storage/templates/transactional-alert-email.html` → populate placeholders → send as email body (minimal: greeting + date + password notice).
2. Load `files_storage/templates/transactional-alert-pdf.html` → populate all transaction fields.
3. Render PDF with `PdfRendererBuilder` (OpenHTMLtoPDF); set `baseUri` from the template's parent directory to resolve `unison-logo-slogan.png`.
4. Encrypt PDF bytes with `AppUtils.convertBase64ToPdf()` using **AES-128**, keyed to the member's **national ID number** as password.
5. Attach encrypted PDF and send via `EmailMessaging.sendEmail()`.
6. Guard: `if (strEmailAddress == null || strEmailAddress.isBlank()) return;` immediately after retrieving email.

---

## 8. React + TypeScript + Vite Frontend

See `references/frontend-patterns.md` for full detail. Conventions:

- **Vite** for bundling; **TypeScript** strict mode.
- Component files: `PascalCase.tsx`; hooks: `use<Name>.ts`; services: `<name>Service.ts`.
- API calls in a dedicated `services/` folder using `fetch` or `axios`; typed with interfaces matching backend DTOs.
- Enums mirrored from backend where applicable (e.g., `ListingStatus`, `Role`, `MembershipStatus`).
- New listings default to `PENDING` status; admin approves.
- Form state via `useState`; no `<form>` submit — use `onClick` handlers.
- Page-level data fetched on mount; guard against stale data on page switch by clearing state before re-fetching.

---

## Reference Files

| File | When to read |
|------|-------------|
| `references/core-beans.md` | Using or reviewing FlexicoreHashMap / FlexicoreArrayList / TransactionWrapper — exact signatures, null behaviour, quirks |
| `references/conf-xml-encryption.md` | Implementing or modifying conf.xml encryption/decryption |
| `references/ussd-menu-pattern.md` | Scaffolding new USSD menu methods or debugging session flow |
| `references/database-patterns.md` | Creating tables, migrations, or DB connection config |
| `references/frontend-patterns.md` | Scaffolding React components, pages, or API service hooks |
