package android.webkit;
/** Só para compilar contra a API 23 (classe real: API 24). Não entra no APK. */
public abstract class ServiceWorkerWebSettings {
    public abstract void setCacheMode(int mode);
    public abstract void setAllowContentAccess(boolean allow);
}
