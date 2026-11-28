package ke.co.skyworld.smp.query_manager.beans;

import java.util.ArrayList;
import java.util.List;

/**
 * SHIM: API-compatible stand-in for Flexicore's TransactionWrapper.
 * As in the real class, addError() does NOT flip hasErrors - call setHasErrors(true).
 */
public class TransactionWrapper<T> {
    private boolean hasErrors;
    private boolean hasWarnings;
    private int statusCode = 200;
    private List<String> errors = new ArrayList<>();
    private List<String> warnings = new ArrayList<>();
    private List<String> messages = new ArrayList<>();
    private List<String> errorsStackTrace = new ArrayList<>();
    private List<String> queryExecutedList = new ArrayList<>();
    private T data;
    private CustomDataCarrier<?> customDataCarrier;

    public TransactionWrapper() {}
    public TransactionWrapper(T data) { this.data = data; }

    public boolean hasErrors() { return hasErrors; }
    public void setHasErrors(boolean hasErrors) { this.hasErrors = hasErrors; }
    public boolean hasWarnings() { return hasWarnings; }
    public void setHasWarnings(boolean hasWarnings) { this.hasWarnings = hasWarnings; }
    public int getStatusCode() { return statusCode; }
    public void setStatusCode(int statusCode) { this.statusCode = statusCode; }
    public T getData() { return data; }
    public void setData(T data) { this.data = data; }

    public FlexicoreHashMap getSingleRecord() {
        if (data == null) return null;
        if (data instanceof FlexicoreHashMap m) return m;
        if (data instanceof FlexicoreArrayList l) return l.isEmpty() ? null : l.get(0);
        if (data instanceof PageableWrapper p) return p.getRecords().getRecord(0);
        throw new IllegalStateException("getSingleRecord() unsupported for " + data.getClass().getName());
    }

    public void addError(String e) { errors.add(e); }
    public void addErrors(List<String> e) { errors.addAll(e); }
    public String getErrors() { return getErrors("\n"); }
    public String getErrors(String delim) { return String.join(delim, errors); }
    public List<String> getErrorsAsList() { return errors; }

    public void addWarning(String w) { warnings.add(w); }
    public void addWarnings(List<String> w) { warnings.addAll(w); }
    public String getWarnings() { return String.join("\n", warnings); }
    public List<String> getWarningsAsList() { return warnings; }

    public void addMessage(String m) { messages.add(m); }
    public String getMessages() { return getMessages("\n"); }
    public String getMessages(String delim) { return String.join(delim, messages); }
    public List<String> getMessagesAsList() { return messages; }

    public void addErrorStackTrace(String s) { errorsStackTrace.add(s); }
    public String getErrorsStackTrace() { return errorsStackTrace.toString(); }
    public List<String> getErrorStackTraceAsList() { return errorsStackTrace; }

    public void addQueryExecuted(String q) { queryExecutedList.add(q); }
    public List<String> getQueriesExecuted() { return queryExecutedList; }
    public TransactionWrapper<T> displayQueriesExecuted() { queryExecutedList.forEach(System.out::println); return this; }

    public CustomDataCarrier<?> getCustomDataCarrier() { return customDataCarrier; }
    public void setCustomDataCarrier(CustomDataCarrier<?> c) { this.customDataCarrier = c; }

    public void copyFrom(TransactionWrapper<?> other) {
        this.hasErrors = other.hasErrors;
        this.hasWarnings = other.hasWarnings;
        this.errors = other.errors;
        this.warnings = other.warnings;
        this.messages = other.messages;
        this.errorsStackTrace = other.errorsStackTrace;
        this.queryExecutedList = other.queryExecutedList;
    }
}
