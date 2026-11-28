package ke.co.skyworld.smp.query_manager.beans;

/** SHIM: minimal paging envelope. */
public class PageableWrapper {
    private FlexicoreArrayList records = new FlexicoreArrayList();
    private long totalRecords;
    private int page;
    private int pageSize;

    public PageableWrapper() {}
    public PageableWrapper(FlexicoreArrayList records, long totalRecords, int page, int pageSize) {
        this.records = records; this.totalRecords = totalRecords; this.page = page; this.pageSize = pageSize;
    }
    public FlexicoreArrayList getRecords() { return records; }
    public long getTotalRecords() { return totalRecords; }
    public int getPage() { return page; }
    public int getPageSize() { return pageSize; }
}
