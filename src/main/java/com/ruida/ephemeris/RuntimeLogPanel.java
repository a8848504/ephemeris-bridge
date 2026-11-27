package com.ruida.ephemeris;

import javax.swing.*;
import javax.swing.text.BadLocationException;
import java.awt.*;
import java.util.ArrayDeque;

final class RuntimeLogPanel extends JPanel {
    private final JTextArea text = new JTextArea();
    private final ArrayDeque<String> pending = new ArrayDeque<>();

    RuntimeLogPanel() {
        super(new BorderLayout());
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setMargin(new Insets(8, 10, 8, 10));
        add(new JScrollPane(text), BorderLayout.CENTER);

        JButton clear = new JButton("一键清除");
        clear.setToolTipText("清除当前窗口中的运行日志");
        clear.addActionListener(e -> {
            synchronized (pending) { pending.clear(); }
            text.setText("");
        });
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        toolbar.add(clear);
        add(toolbar, BorderLayout.PAGE_START);
    }

    void append(String message) {
        synchronized (pending) {
            if (pending.size() >= 500) pending.removeFirst();
            pending.addLast(message);
        }
    }

    // The Swing timer and the clear button both run on the event dispatch thread.
    void flush() {
        StringBuilder batch = new StringBuilder();
        synchronized (pending) {
            while (!pending.isEmpty()) batch.append(pending.removeFirst()).append('\n');
        }
        if (batch.length() == 0) return;
        text.append(batch.toString());
        if (text.getLineCount() > 600) {
            try { text.replaceRange("", 0, text.getLineStartOffset(text.getLineCount() - 500)); }
            catch (BadLocationException e) { throw new IllegalStateException(e); }
        }
        text.setCaretPosition(text.getDocument().getLength());
    }
}
