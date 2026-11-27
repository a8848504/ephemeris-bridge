package com.ruida.ephemeris;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

final class ProfileForm extends JPanel {
    final String role;
    final Path path;
    private final Map<String, JComponent> editors = new LinkedHashMap<>();
    private final Properties defaults = new Properties();
    private Properties loaded = new Properties();
    private int row;

    ProfileForm(String role, Path path) {
        super(new GridBagLayout());
        this.role = role;
        this.path = path;
        boolean cloud = role.equals("cloud");
        setBorder(new EmptyBorder(0, 18, 12, 18));
        section("网关连接");
        field("listen.host", "监听地址", "0.0.0.0");
        field("listen.port", "TCP 监听端口", cloud ? "7100" : "7115");
        field("gateway.idle.seconds", "连接空闲超时（秒）", "180");
        field("gateway.max.connections", "最大连接数", "32");
        if (cloud) {
            section("厂家星历");
            secret("provider.url", "下载地址（含凭据）",
                    "http://uagnss.allystar.com/ephemeris/HD_BDS.hdb?compid=YOUR_COMPID&token=YOUR_TOKEN");
            field("provider.refresh.seconds", "取数周期（秒）", "14400");
            field("provider.retry.seconds", "失败重试间隔（秒）", "60");
            field("provider.max.age.seconds", "星历最长使用时间（秒）", "86400");
            section("星历推送");
            field("gateway.resend.seconds", "完整星历补发间隔（秒）", "60");
            field("ephemeris.chunk.size", "分片大小（字节）", "800");
            field("gateway.chunk.delay.ms", "分片间隔（毫秒）", "300");
        } else {
            section("现场 Redis");
            field("redis.host", "主机地址", "127.0.0.1");
            field("redis.port", "端口", "6379");
            field("redis.database", "数据库编号", "0");
            field("redis.username", "用户名（可选）", "");
            secret("redis.password", "密码（可选）", "");
            addField("redis.format", "存储格式", "raw", new JComboBox<>(new String[]{"raw", "jackson-base64"}), null);
            JLabel key = new JLabel("EPHEMERIS_KEY");
            add(new JLabel("写入键"), cell(0, row, 0));
            add(key, cell(1, row++, 1));
        }
        GridBagConstraints space = cell(0, row, 0);
        space.weighty = 1;
        add(Box.createVerticalGlue(), space);
        populate(new Properties());
    }

    private GridBagConstraints cell(int column, int line, double weight) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = column;
        c.gridy = line;
        c.weightx = weight;
        c.anchor = GridBagConstraints.WEST;
        c.fill = weight == 0 ? GridBagConstraints.NONE : GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(3, 0, 3, column == 0 ? 16 : 0);
        return c;
    }

    private void section(String title) {
        JLabel label = new JLabel(title);
        label.setFont(label.getFont().deriveFont(Font.BOLD));
        GridBagConstraints c = cell(0, row++, 1);
        c.gridwidth = 2;
        c.insets = new Insets(12, 0, 4, 0);
        add(label, c);
    }

    private void field(String key, String title, String value) {
        addField(key, title, value, new JTextField(24), null);
    }

    private void secret(String key, String title, String value) {
        JPasswordField edit = new JPasswordField(24);
        char mask = edit.getEchoChar();
        JCheckBox show = new JCheckBox("显示");
        show.getAccessibleContext().setAccessibleName("显示" + title);
        show.addActionListener(e -> edit.setEchoChar(show.isSelected() ? (char) 0 : mask));
        JPanel group = new JPanel(new BorderLayout(6, 0));
        group.add(edit);
        group.add(show, BorderLayout.EAST);
        addField(key, title, value, edit, group);
    }

    private void addField(String key, String title, String value, JComponent editor, JPanel group) {
        JLabel label = new JLabel(title);
        label.setLabelFor(editor);
        editor.setToolTipText(key);
        editors.put(key, editor);
        defaults.setProperty(key, value);
        add(label, cell(0, row, 0));
        add(group == null ? editor : group, cell(1, row++, 1));
    }

    void load(Path file) throws IOException {
        Properties properties = new Properties();
        try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        if (properties.containsKey(role.equals("local") ? "provider.url" : "redis.host"))
            throw new IllegalArgumentException("配置文件属于另一种运行模式");
        populate(properties);
    }

    private void populate(Properties properties) {
        loaded = properties;
        if (!loaded.containsKey("ephemeris.chunk.size") && loaded.containsKey("gateway.chunk.bytes"))
            loaded.setProperty("ephemeris.chunk.size", loaded.getProperty("gateway.chunk.bytes"));
        editors.forEach((key, editor) -> {
            String value = loaded.getProperty(key, defaults.getProperty(key));
            if (editor instanceof JTextComponent input) input.setText(value);
            else if (editor instanceof JComboBox<?> choice) choice.setSelectedItem(value);
        });
    }

    Properties values() {
        Properties current = new Properties();
        current.putAll(loaded);
        editors.forEach((key, editor) -> {
            String value;
            if (editor instanceof JPasswordField password) value = new String(password.getPassword());
            else if (editor instanceof JTextComponent input) value = input.getText().strip();
            else value = (String) ((JComboBox<?>) editor).getSelectedItem();
            current.setProperty(key, value);
        });
        return current;
    }

    void save(Properties values) throws IOException {
        Files.createDirectories(path.getParent());
        Path pending = Files.createTempFile(path.getParent(), role + "-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(pending, StandardCharsets.UTF_8)) {
                values.store(writer, "Ephemeris Bridge / " + role);
            }
            try {
                Files.move(pending, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(pending, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(pending); }
        loaded = values;
    }

    void setEditable(boolean enabled) {
        for (JComponent editor : editors.values()) editor.setEnabled(enabled);
    }
}
