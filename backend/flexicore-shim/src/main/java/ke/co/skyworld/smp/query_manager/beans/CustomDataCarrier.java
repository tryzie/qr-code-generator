package ke.co.skyworld.smp.query_manager.beans;

/** SHIM: generic side-channel payload holder. */
public class CustomDataCarrier<T> {
    private T data;
    public CustomDataCarrier() {}
    public CustomDataCarrier(T data) { this.data = data; }
    public T getData() { return data; }
    public void setData(T data) { this.data = data; }
}
