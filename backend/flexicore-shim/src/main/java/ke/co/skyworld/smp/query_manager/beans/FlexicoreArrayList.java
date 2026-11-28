package ke.co.skyworld.smp.query_manager.beans;

import java.util.*;

/** SHIM: API-compatible stand-in for the Flexicore result-set bean. */
public class FlexicoreArrayList extends ArrayList<FlexicoreHashMap> {
    private String tableName = "[Undeclared]";

    public FlexicoreArrayList() { super(); }
    public FlexicoreArrayList(String tableName) { super(); this.tableName = tableName; }
    public FlexicoreArrayList(List<? extends FlexicoreHashMap> list) { super(list); }

    public FlexicoreArrayList addNewRecord(FlexicoreHashMap map) { add(map); return this; }
    public FlexicoreHashMap getRecord(int i) { return isEmpty() ? null : get(i); }

    public List<String> getValuesForColumn(String col) {
        List<String> out = new ArrayList<>();
        for (FlexicoreHashMap m : this) out.add(m.get(col).toString());
        return out;
    }

    public LinkedHashSet<String> generateSetFromValues(String col) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (FlexicoreHashMap m : this) { String v = m.getStringValue(col); if (v != null) out.add(v); }
        return out;
    }

    public void setCommonFieldAndValue(String field, Object val) { for (FlexicoreHashMap m : this) m.put(field, val); }
    public void copyFrom(FlexicoreArrayList other) { if (other != null) addAll(other); }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public FlexicoreArrayList copyFrom(List<LinkedHashMap> list) {
        if (list != null) for (LinkedHashMap m : list) add(new FlexicoreHashMap((Map<String, ?>) m));
        return this;
    }

    public String getTableName() { return tableName; }
}
