package ke.co.skyworld.smp.query_manager.beans;

import java.text.SimpleDateFormat;
import java.util.*;

/**
 * SHIM: API-compatible stand-in for the Flexicore query-manager bean so EventDrop builds standalone.
 * Build with -Pflexicore to use the real library instead.
 */
public class FlexicoreHashMap extends LinkedHashMap<String, Object> {
    private String tableName = "[Undeclared]";

    public FlexicoreHashMap() { super(); }
    public FlexicoreHashMap(String tableName) { super(); this.tableName = tableName; }
    public FlexicoreHashMap(int cap) { super(cap); }
    public FlexicoreHashMap(Map<? extends String, ?> map) { super(); if (map != null) putAll(map); }

    public FlexicoreHashMap putValue(String col, Object val) { put(col, val); return this; }
    public FlexicoreHashMap addQueryArgument(String name, Object val) { put(name, val); return this; }

    public FlexicoreHashMap copyFrom(Map<String, ?> map) { if (map != null) putAll(map); return this; }
    public FlexicoreHashMap copyFrom(Map<String, ?> map, String... cols) { return copyFrom(map, false, cols); }
    public FlexicoreHashMap copyFrom(Map<String, ?> map, boolean isExclude, String... cols) {
        if (map == null) return this;
        Set<String> set = new HashSet<>(Arrays.asList(cols));
        for (Map.Entry<String, ?> e : map.entrySet()) {
            boolean listed = set.contains(e.getKey());
            if (isExclude != listed) put(e.getKey(), e.getValue());
        }
        return this;
    }

    public FlexicoreHashMap setTableName(String tableName) { this.tableName = tableName; return this; }
    public String getTableName() { return tableName; }

    @SuppressWarnings("unchecked")
    public <T> T getValue(String col) { return (T) get(col); }
    @SuppressWarnings("unchecked")
    public <T> T getValueOrDefault(String col, T def) { return containsKey(col) ? (T) get(col) : def; }
    @SuppressWarnings("unchecked")
    public <T> T getValueOrIfNull(String col, T repl) { Object v = get(col); return v == null ? repl : (T) v; }

    public String getStringValue(String col) { Object v = get(col); return v == null ? null : v.toString(); }
    public String getStringValueOrDefault(String col, String def) { return containsKey(col) ? get(col).toString() : def; }
    public String getStringValueOrIfNull(String col, String repl) { Object v = get(col); return v == null ? repl : v.toString(); }

    public Date getDateValue(String col) { return getDateValue(col, "yyyy-MM-dd HH:mm:ss"); }
    public Date getDateValue(String col, String pattern) {
        try { return new SimpleDateFormat(pattern).parse(get(col).toString()); }
        catch (java.text.ParseException e) { e.printStackTrace(); return null; }
    }

    @SuppressWarnings("unchecked")
    public FlexicoreHashMap getFlexicoreHashMap(String col) {
        Object v = get(col);
        if (v == null) return null;
        if (v instanceof FlexicoreHashMap f) return f;
        if (v instanceof Map<?, ?> m) return new FlexicoreHashMap((Map<String, ?>) m);
        throw new RuntimeException("Value for '" + col + "' is not a map");
    }

    @SuppressWarnings("unchecked")
    public FlexicoreArrayList getFlexicoreArrayList(String col) {
        Object v = get(col);
        if (v == null) return null;
        if (v instanceof FlexicoreArrayList f) return f;
        if (v instanceof List<?> l) return new FlexicoreArrayList().copyFrom((List<LinkedHashMap>) l);
        throw new RuntimeException("Value for '" + col + "' is not a list");
    }

    public List<String> getAllColumns() { return new ArrayList<>(keySet()); }
    public String getAllColumnsStringed() { return String.join(",", keySet()); }
    @SuppressWarnings("unchecked")
    public <T> List<T> getAllValues() { return new ArrayList<>((Collection<T>) values()); }
    public FlexicoreHashMap getSpecifiedColumnsCellValues(String[] cols) { return new FlexicoreHashMap().copyFrom(this, cols); }
    public FlexicoreHashMap removeColumn(String col) { remove(col); return this; }
    public FlexicoreHashMap cloneMe() { return new FlexicoreHashMap(this); }
}
