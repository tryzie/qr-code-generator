# USSD Menu Pattern

## Method Signature

```java
public USSDResponse displayMenu_<FeatureName>(USSDRequest theUSSDRequest) {
    USSDResponse theUSSDResponse = null;
    String strMobileNumber = Long.toString(theUSSDRequest.getUSSDMobileNo());
    String strHeader = "UNISON SACCO\n<Feature Title>";

    String strCase = theUSSDRequest.getUSSDData()
        .getOrDefault(AppConstants.USSDDataType.<FEATURE>_CASE.name(), "MENU");

    switch (strCase) {
        case "MENU": { ... break; }
        case "CONFIRM": { ... break; }
        case "YES": { ... break; }
        case "NO": { ... break; }
        default: { ... break; }
    }
    return theUSSDResponse;
}
```

---

## Session Data Rules

| Rule | Detail |
|------|--------|
| Store primitives directly | `String`, `Long`, `Double` → store as-is |
| Store objects as JSON | `ObjectMapper.writeValueAsString(obj)` → stored; `Utils.toHashMap(str)` → retrieved |
| Never `String.valueOf(map)` | Results in `"{key=value}"` not valid JSON — causes NPE downstream |
| Key naming | Always `AppConstants.USSDDataType.<KEY>.name()` |

### Serialize / Deserialize pattern

```java
// Store a FlexicoreHashMap or HashMap as session value:
String strJson = new ObjectMapper().writeValueAsString(someHashMap);
theUSSDRequest.getUSSDData().put(AppConstants.USSDDataType.SOME_KEY.name(), strJson);

// Retrieve:
String strJson = theUSSDRequest.getUSSDData().get(AppConstants.USSDDataType.SOME_KEY.name());
HashMap<String, String> hmData = Utils.toHashMap(strJson);
String strField = hmData.get("field_name");
```

---

## Display Helpers

```java
// Render a list of options with Home and Exit
theAppMenus.displayMenu_GeneralSelectWithHomeAndExit(
    theUSSDRequest,
    AppConstants.USSDDataType.FEATURE_END,
    "NO",
    theArrayListUSSDSelectOption
);

// Render a free-text input prompt
theAppMenus.displayMenu_GeneralInput(
    theUSSDRequest,
    strPrompt,
    AppConstants.USSDDataType.NEXT_STEP,
    USSDConstants.USSDInputType.NUMERIC,  // or STRING
    "NO"
);

// Render a simple message (no input)
theAppMenus.displayMenu_GeneralMessage(
    theUSSDRequest,
    strMessage,
    AppConstants.USSDDataType.FEATURE_END
);
```

## SELECT Option list

```java
ArrayList<USSDResponseSELECTOption> opts = new ArrayList<>();
USSDResponseSELECTOption.setUSSDSelectOption(opts, strHeader + "\n" + strBody);
```

---

## Async Thread for Payment Calls

```java
String strSessionID = MBankingUtils.generateTransactionIDFromSession(
    MBankingConstants.AppTransID.USSD,
    theUSSDRequest.getUSSDSessionID(),
    theUSSDRequest.getSequence()
);
String strTraceID = theUSSDRequest.getUSSDTraceID();

// Capture all needed values before entering lambda (effectively final)
final String finalAmount = strAmount;
final String finalReceiver = strReceiverNumber;

Thread worker = new Thread(() -> {
    PESAAPI api = new PESAAPI();
    api.pesa_C2B_Request(
        strOriginatorID, finalReceiver, strReceiverDetails,
        strAccountNumber, "KES", lnAmount,
        "ACCOUNT_DEPOSIT", strReference,
        "USSD", "MBANKING",
        strTraceID, strSessionID
    );
});
worker.start();
```

> Note: For features requiring controlled concurrency, inject a shared `ExecutorService` instead.

---

## Common Bugs to Avoid

1. **Session key never populated**: if `theUSSDRequest.getUSSDData().get(KEY)` returns null, trace back to the `displayMenu_` call that renders the input screen — ensure the same `USSDDataType` is passed as the destination key.
2. **`strReceiver` dual-purpose**: never use the same variable as both a display prompt and an API parameter. Use `strReceiverDisplay` vs `strReceiverNumber`.
3. **Missing null guard on session values**: always null-check before calling `.equalsIgnoreCase()` or `hashCode()` on session strings.
4. **`String.valueOf()` on map**: use `ObjectMapper.writeValueAsString()`.
