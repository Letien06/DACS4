package com.p2p.client.ui.social.component;

import java.awt.BorderLayout;
import java.awt.Dimension;
import javax.swing.JPanel;

/** A card that keeps its preferred height in a vertical list. */
final class CardPanel extends JPanel {
    CardPanel() {
        super(new BorderLayout(12, 12));
    }
    @Override public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
    }
}
