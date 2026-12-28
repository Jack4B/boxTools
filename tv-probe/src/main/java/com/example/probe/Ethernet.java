package com.example.probe;

import android.content.Context;
import android.content.ContextWrapper;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Looper;

import java.lang.reflect.Field;

/**
 * Uruchamia Ethernet w emulatorze Google TV 12. Ten obraz oznacza go jako sieć zastrzeżoną, więc system sam o nią nie prosi,
 * a tylko do niej dochodzą połączenia z komputera. Działa z uprawnieniami powłoki, dopóki żyje proces:
 * CLASSPATH=<apk> app_process / com.example.probe.Ethernet
 */
public final class Ethernet {
    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        Class<?> threads = Class.forName("android.app.ActivityThread");
        Object thread = threads.getMethod("systemMain").invoke(null);
        Context system = (Context) threads.getMethod("getSystemContext").invoke(thread);
        ConnectivityManager networks = system.getSystemService(ConnectivityManager.class);
        // System sprawdza, czy podany pakiet należy do tego, kto pyta, a my działamy jako powłoka.
        Field context = ConnectivityManager.class.getDeclaredField("mContext");
        context.setAccessible(true);
        context.set(networks, new ContextWrapper(system) {
            @Override public String getPackageName() { return "com.android.shell"; }
            @Override public String getOpPackageName() { return "com.android.shell"; }
        });
        NetworkRequest request = new NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .removeCapability(28) // NOT_VCN_MANAGED, ukryte w SDK
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build();
        networks.requestNetwork(request, new ConnectivityManager.NetworkCallback() {
            @Override public void onLinkPropertiesChanged(Network network, LinkProperties properties) {
                System.out.println(properties.getLinkAddresses());
            }
        });
        System.out.println("czekam");
        Looper.loop();
    }
}
