package com.example.probe;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Looper;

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
        ConnectivityManager networks = system.createPackageContext("com.android.shell", 0).getSystemService(ConnectivityManager.class);
        NetworkRequest request = new NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VCN_MANAGED)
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
