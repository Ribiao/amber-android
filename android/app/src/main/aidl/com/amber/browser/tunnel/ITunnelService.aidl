package com.amber.browser.tunnel;

import com.amber.browser.tunnel.ITunnelCallback;

interface ITunnelService {
    void start(String engine, String configJson, ITunnelCallback callback);
    String getAccessNodes();
    void stop();
}
