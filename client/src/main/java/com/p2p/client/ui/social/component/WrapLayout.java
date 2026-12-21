package com.p2p.client.ui.social.component;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;

/** Flow layout whose preferred height accounts for wrapped rows. */
final class WrapLayout extends FlowLayout {
    WrapLayout() { super(FlowLayout.LEFT, 8, 4); }
    @Override public Dimension preferredLayoutSize(Container target) {
        synchronized (target.getTreeLock()) {
            int width = target.getWidth();
            if (width <= 0 && target.getParent() != null) width = target.getParent().getWidth();
            if (width <= 0) width = 620;
            Insets in = target.getInsets();
            int available = Math.max(1, width - in.left - in.right - 2 * getHgap());
            int x = 0, y = 0, rowHeight = 0, max = 0;
            for (Component c : target.getComponents()) {
                if (c.isVisible()) {
                    Dimension d = c.getPreferredSize();
                    if (x > 0 && x + getHgap() + d.width > available) {
                        max = Math.max(max, x);
                        y += rowHeight + getVgap();
                        x = 0;
                        rowHeight = 0;
                    }
                    if (x > 0) x += getHgap();
                    x += d.width;
                    rowHeight = Math.max(rowHeight, d.height);
                }
            }
            return new Dimension(Math.max(max, x) + in.left + in.right + 2 * getHgap(),
                    y + rowHeight + in.top + in.bottom + 2 * getVgap());
        }
    }
}
