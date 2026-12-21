package com.amber.browser.tunnel;

oneway interface ITunnelCallback {
    void onStatusChanged(String state, String detail);
    void onOpenLoginUrl(String url, String userCode);
    void onStarted(int port);
    void onStartError(String message);
}
