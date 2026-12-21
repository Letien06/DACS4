package com.p2p.client;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.Theme;
import javax.swing.SwingUtilities;

public final class ClientMain {
    private ClientMain() { }
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            Theme.install();
            new SocialWindow().setVisible(true);
        });
    }
}
