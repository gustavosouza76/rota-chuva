package android.webkit;
/** Só para compilar contra a API 23: a classe real existe no Android 7+ (API 24). Não entra no APK. */
public abstract class ServiceWorkerController {
    public static ServiceWorkerController getInstance() { throw new RuntimeException("stub"); }
    public abstract ServiceWorkerWebSettings getServiceWorkerWebSettings();
    public abstract void setServiceWorkerClient(ServiceWorkerClient client);
}
