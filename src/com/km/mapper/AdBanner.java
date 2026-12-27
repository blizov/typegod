package com.km.mapper;

import android.content.Context;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * Нижний баннер главного меню 320×50 dp.
 * Есть интернет: место под РСЯ (Yandex Mobile Ads), SDK пока не подключён.
 * Нет интернета: своя реклама из res/drawable/house_ad.png (если файла нет, текст).
 *
 * Подключение РСЯ: нужна сборка через Gradle и com.yandex.android:mobileads;
 * в showNetworkAd() поставить BannerAdView и заменить BLOCK_ID на свой.
 * Инициализировать SDK только из MainActivity, не из OverlayService.
 */
final class AdBanner extends FrameLayout {
    static final String BLOCK_ID = "demo-banner-yandex";    // демо-блок для проверки

    private final ConnectivityManager network;
    private Boolean shownOnline;

    private final ConnectivityManager.NetworkCallback watcher =
            new ConnectivityManager.NetworkCallback() {
        @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities caps) {
            boolean online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            post(() -> show(online));
        }
        @Override public void onLost(Network n) {
            post(() -> show(false));
        }
    };

    private final android.view.View backdrop;

    AdBanner(Context c, android.view.View backdrop) {
        super(c);
        this.backdrop = backdrop;
        network = c.getSystemService(ConnectivityManager.class);
        int pad = Glass.dp(c, 8);
        setPadding(pad, pad, pad, pad);
        NetworkCapabilities now = network.getNetworkCapabilities(network.getActiveNetwork());
        show(now != null && now.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        network.registerDefaultNetworkCallback(watcher);
    }

    @Override protected void onDetachedFromWindow() {
        network.unregisterNetworkCallback(watcher);
        super.onDetachedFromWindow();
    }

    private void show(boolean online) {
        if (shownOnline != null && shownOnline == online) return;
        shownOnline = online;
        removeAllViews();
        if (online) showNetworkAd(); else showHouseAd();
    }

    private void showNetworkAd() {
        slot(text("Место для рекламы (РСЯ)"));
    }

    private void showHouseAd() {
        int id = getResources().getIdentifier("house_ad", "drawable", getContext().getPackageName());
        if (id == 0) {
            slot(text("Здесь будет своя реклама"));
            return;
        }
        ImageView image = new ImageView(getContext());
        image.setImageResource(id);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        slot(image);
    }

    private TextView text(String value) {
        TextView t = new TextView(getContext());
        t.setText(value);
        t.setTextSize(12);
        t.setTextColor(Color.LTGRAY);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private void slot(android.view.View v) {
        Glass.lens(v, backdrop, 16, 2, 0x44000820, 12, 24);
        addView(v, new LayoutParams(Glass.dp(getContext(), 320), Glass.dp(getContext(), 50),
                Gravity.CENTER));
    }
}
