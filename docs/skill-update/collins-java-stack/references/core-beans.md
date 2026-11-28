# Core Beans — FlexicoreHashMap, FlexicoreArrayList, TransactionWrapper

Package: `ke.co.skyworld.smp.query_manager.beans` (library jar from the `smp` query manager; decompiled source is the reference, do not re-implement these classes).

```java
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreArrayList;
import ke.co.skyworld.smp.query_manager.beans.TransactionWrapper;
```

---

## FlexicoreHashMap  (extends `LinkedHashMap<String, Object>`)

One DB row / one JSON object / one named-query argument set. **Insertion-ordered.** Has an optional `tableName` (default `"[Undeclared]"`) used only for debug printing.

### Constructors
`()`, `(String tableName)`, `(int cap)`, `(int cap, float lf)`, `(int cap, String tableName)`, `(int cap, float lf, String tableName)`, `(int cap, float lf, boolean accessOrder[, String tableName])`, `(Map<? extends String,?> map)`

### Writing (all fluent — return `this`)
| Method | Notes |
|---|---|
| `putValue(col, val)` | Same as `put`, but chainable |
| `addQueryArgument(name, val)` | Identical to `putValue`; use it when the map is a named-query argument set (reads better) |
| `copyFrom(map)` | Copies every entry; null-safe |
| `copyFrom(map, String... cols)` | Copies only the listed cols that exist in source |
| `copyFrom(map, boolean isExclude, String... cols)` | `true` = copy everything *except* cols |
| `setTableName(name)` | Fluent |

### Reading
| Method | Returns | Null behaviour |
|---|---|---|
| `getValue(col)` | `<T> T` (unchecked generic cast) | null if absent |
| `getValueOrDefault(col, def)` | `<T> T` | default only if **key absent** (a key mapped to null returns null) |
| `getValueOrIfNull(col, repl)` | `<T> T` | replacement if absent **or** null |
| `getStringValue(col)` | `String` | **null if absent/null** — NOT empty string |
| `getStringValueOrDefault(col, def)` | `String` | ⚠ NPE if key present but value null (calls `toString()` on null) |
| `getStringValueOrIfNull(col, repl)` | `String` | Safe — preferred when a fallback is needed |
| `getDateValue(col[, pattern])` | `java.util.Date` | Default pattern `yyyy-MM-dd HH:mm:ss`; NPE if value null; parse failure prints stack trace and returns null |
| `getFlexicoreHashMap(col)` | `FlexicoreHashMap` | null if absent; wraps a plain `LinkedHashMap`; throws `RuntimeException` for any other type |
| `getFlexicoreArrayList(col)` | `FlexicoreArrayList` | null if absent; wraps a `List<LinkedHashMap>` via `copyFrom`; throws `RuntimeException` otherwise |

### Introspection / utility
`getAllColumns()` → `List<String>` · `getAllColumnsStringed()` → `"a,b,c"` · `getAllValues()` → `<T> List<T>` · `getSpecifiedColumnsCellValues(String[] cols)` → new map with just those cols · `getLongestField()` · `removeColumn(col)` · `cloneMe()` (shallow copy, tableName is **not** carried over)

### Debug printing (stdout)
`printRecordTabular()`, `printRecordVerticalLabelled()`, `printRecordVerticalLabelled(String... exclude)`

---

## FlexicoreArrayList  (extends `ArrayList<FlexicoreHashMap>`)

A result set: list of rows, optional `tableName`.

| Method | Notes |
|---|---|
| `new FlexicoreArrayList()` / `(String tableName)` / `(List<? extends FlexicoreHashMap>)` | |
| `addNewRecord(map)` | Same as `add` |
| `getRecord(i)` | Returns null if list is empty; otherwise `get(i)` (still throws IOOBE if `i` out of range on a non-empty list) |
| `getValuesForColumn(col)` | `List<String>` — ⚠ NPE if any row has null in that col |
| `getValuesForColumnAsMap(col)` | `HashMap<String,Object>` of value→null (used as a de-dup/lookup set); same NPE risk |
| `generateSetFromValues(col)` | `LinkedHashSet<String>` — null-safe (uses `getStringValue`); keeps order |
| `setCommonFieldAndValue(field, val)` | Puts the same field/value on every row |
| `copyFrom(FlexicoreArrayList)` | `addAll`, null-safe, returns void |
| `copyFrom(List<LinkedHashMap>)` | Wraps each into a `FlexicoreHashMap`; returns `this` (used when deserialising JSON) |
| `printRecordsTabular()`, `printRecordsVerticallyLabelled()`, `printColumnsOnly()` | Debug stdout only |

---

## TransactionWrapper<T>

Uniform result envelope for every API/service/DB call. `T` is usually `FlexicoreHashMap`, `FlexicoreArrayList`, `Boolean`, or `PageableWrapper`.

### State
`hasErrors`, `hasWarnings`, `statusCode`, `errors`, `warnings`, `messages`, `errorsStackTrace`, `queryExecutedList`, `data` (`T`), `customDataCarrier`

### Construction
`new TransactionWrapper<>()` — empty, no errors.
`new TransactionWrapper<>(T data)` — pre-populated data.

### Flags are manual
`addError(...)` / `addErrors(...)` do **not** set `hasErrors`. Always pair them:
```java
wrapper.setHasErrors(true);
wrapper.addError("Member not found");
wrapper.setStatusCode(404);
```
Same for warnings → `setHasWarnings(true)`.

### Accessors
| Method | Returns |
|---|---|
| `hasErrors()`, `hasWarnings()` | `boolean` |
| `getData()` / `setData(T)` | `T` |
| `getSingleRecord()` | `FlexicoreHashMap` — handles `FlexicoreArrayList` (first row, null if empty), `FlexicoreHashMap`, `PageableWrapper`; null if data null; **throws `IllegalStateException` for any other `T`** (e.g. `Boolean`) |
| `getErrors()` / `getErrors(delim)` | **`String`** joined (default delimiter `\n`) |
| `getErrorsAsList()` | `List<String>` |
| `getWarnings()`, `getMessages()` (+ `(delim)` for messages, `AsList()` variants) | same pattern |
| `getErrorsStackTrace()` | `String` (`List.toString()`); `getErrorStackTraceAsList()` for the list |
| `getStatusCode()` / `setStatusCode(int)` | `int` |
| `getCustomDataCarrier()` / `setCustomDataCarrier(...)` | `CustomDataCarrier<?>` |
| `addMessage`, `addWarning(s)`, `addErrorStackTrace`, `addQueryExecuted` | append |
| `getQueriesExecuted()` | `List<String>` of raw SQL |
| `displayQueriesExecuted()` (+ `(boolean notFormatted)`, `(int index)`, `(int index, boolean notFormatted)`) | Prints SQL via `SQLFormatter.format`; returns `this` for chaining |

### copyFrom
`newWrapper.copyFrom(other)` copies flags + errors/warnings/messages/stack traces/queries (by reference). It does **not** copy `data`, `statusCode`, or `customDataCarrier` — set those yourself.

```java
TransactionWrapper<FlexicoreHashMap> out = new TransactionWrapper<>();
TransactionWrapper<FlexicoreArrayList> dbRes = dbCall(...);
if (dbRes.hasErrors()) {
    out.copyFrom(dbRes);
    out.setStatusCode(dbRes.getStatusCode());
    return out;
}
```

---

## Known quirks to code around (don't "fix" silently — mention if relevant)

1. `getStringValue` returns **null**, not `""` — guard before `.trim()`/`.equals()`, or use `getStringValueOrIfNull(col, "")`.
2. `getStringValueOrDefault` and `getDateValue` NPE on explicit-null values.
3. `getValuesForColumn` / `getValuesForColumnAsMap` NPE on null cells; use `generateSetFromValues` if nulls are possible.
4. `displayQueriesExecuted(int index, …)` always prints `queryExecutedList.get(0)` regardless of `index` (decompiled behaviour).
5. `abbreviateString` only appends `...` when the truncated length is exactly 20 (cosmetic; debug printing only).
6. `cloneMe()` is shallow and drops `tableName`.
7. `getFlexicoreHashMap` / `getFlexicoreArrayList` convert plain Jackson `LinkedHashMap` / `List<LinkedHashMap>` — so JSON parsed into `Map` round-trips cleanly; any other type throws.
8. Never `String.valueOf(map)` for serialisation — use `ObjectMapper.writeValueAsString`.

## Idiomatic usage

```java
// Named-query arguments
FlexicoreHashMap args = new FlexicoreHashMap()
    .addQueryArgument("member_id", memberId)
    .addQueryArgument("status", "ACTIVE");

// Build a response
FlexicoreHashMap resp = new FlexicoreHashMap()
    .putValue("account_no", acc)
    .putValue("balance", bal);
TransactionWrapper<FlexicoreHashMap> ok = new TransactionWrapper<>(resp);

// Consume
if (wrapper.hasErrors()) { String msg = wrapper.getErrors(); ... }
FlexicoreArrayList rows = wrapper.getData();
for (FlexicoreHashMap row : rows) {
    String name = row.getStringValueOrIfNull("full_name", "");
}
```
