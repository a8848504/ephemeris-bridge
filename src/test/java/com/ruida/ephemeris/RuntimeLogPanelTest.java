package com.ruida.ephemeris;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeLogPanelTest {
    @Test void clearDropsVisibleAndQueuedLinesAndKeepsNewLines() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            RuntimeLogPanel panel = new RuntimeLogPanel();
            BorderLayout layout = (BorderLayout) panel.getLayout();
            JScrollPane pane = (JScrollPane) layout.getLayoutComponent(BorderLayout.CENTER);
            JTextArea text = (JTextArea) pane.getViewport().getView();
            JPanel toolbar = (JPanel) layout.getLayoutComponent(BorderLayout.PAGE_START);
            JButton clear = (JButton) toolbar.getComponent(0);

            panel.append("已显示");
            panel.flush();
            assertEquals("已显示\n", text.getText());
            panel.append("待显示");
            clear.doClick(0);
            assertEquals("", text.getText());
            panel.append("清除后的日志");
            panel.flush();
            assertEquals("清除后的日志\n", text.getText());
        });
    }
}
