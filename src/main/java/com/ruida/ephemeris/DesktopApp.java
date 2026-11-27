package com.ruida.ephemeris;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.net.BindException;
import java.nio.file.*;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;

final class DesktopApp {
    private final JFrame frame = new JFrame("汇聚星历同步  v" + DesktopUpdates.CURRENT);
    private final JButton update = new JButton("在线升级");
    private final JLabel versionStatus = new JLabel();
    private DesktopUpdates.Version lastNotified;
    private final DesktopUpdates updates = new DesktopUpdates();
    private final JComboBox<String> modes = new JComboBox<>(new String[]{"现场端 · 写入 Redis", "云端 · 获取星历"});
    private final JLabel status = new JLabel("已停止");
    private final JLabel file = new JLabel();
    private final JPanel forms = new JPanel(new CardLayout());
    private final JTabbedPane tabs = new JTabbedPane();
    private final RuntimeLogPanel logs = new RuntimeLogPanel();
    private final JButton load = new JButton("导入配置…"), save = new JButton("保存配置");
    private final JButton start = new JButton("启动服务"), stop = new JButton("停止服务");
    private final ProfileForm local, cloud;
    private Bridge active;
    private boolean closing;
    private int restartCode;

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); }
            catch (Exception ignored) {}
            new DesktopApp().show(args.length > 0 && args[0].equals("cloud"), args.length > 1 && Boolean.parseBoolean(args[1]));
        });
    }

    DesktopApp() {
        Path directory = DesktopUpdates.home().resolve("config");
        local = new ProfileForm("local", directory.resolve("local.properties"));
        cloud = new ProfileForm("cloud", directory.resolve("cloud.properties"));
    }

    private void show(boolean cloudMode, boolean resume) {
        JPanel layout = new JPanel(new BorderLayout(0, 12));
        layout.setBorder(new EmptyBorder(16, 18, 14, 18));
        JPanel header = new JPanel(new BorderLayout());
        JPanel modeBox = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        JLabel label = new JLabel("运行模式");
        label.setLabelFor(modes);
        modeBox.add(label);
        modeBox.add(modes);
        header.add(modeBox);
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 0));
        tools.add(status);
        tools.add(update);
        header.add(tools, BorderLayout.LINE_END);
        header.add(versionStatus, BorderLayout.PAGE_END);
        versionStatus.setBorder(new EmptyBorder(5, 6, 0, 0));
        layout.add(header, BorderLayout.PAGE_START);
        for (ProfileForm form : new ProfileForm[]{local, cloud}) {
            JScrollPane pane = new JScrollPane(form);
            pane.getVerticalScrollBar().setUnitIncrement(18);
            forms.add(pane, form.role);
        }
        tabs.addTab("运行配置", forms);
        tabs.addTab("运行日志", logs);
        layout.add(tabs);
        JPanel footer = new JPanel(new BorderLayout(0, 8));
        footer.add(file, BorderLayout.PAGE_START);
        JPanel actions = new JPanel(new BorderLayout());
        JPanel files = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
        files.add(load);
        files.add(save);
        JPanel run = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
        run.add(stop);
        run.add(start);
        actions.add(files, BorderLayout.LINE_START);
        actions.add(run, BorderLayout.LINE_END);
        footer.add(actions);
        layout.add(footer, BorderLayout.PAGE_END);
        frame.setContentPane(layout);
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                if (restartCode != 0) return;
                if (active == null) frame.dispose();
                else if (JOptionPane.showConfirmDialog(frame, "停止当前服务并退出？", "汇聚星历同步",
                        JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
                    closing = true;
                    stopService();
                }
            }
        });
        update.addActionListener(e -> checkUpdate(true));
        modes.setSelectedIndex(cloudMode ? 1 : 0);
        modes.addActionListener(e -> selectMode());
        load.addActionListener(e -> importProfile());
        save.addActionListener(e -> apply(false));
        start.addActionListener(e -> apply(true));
        stop.addActionListener(e -> stopService());
        stop.setEnabled(false);
        selectMode();
        frame.setMinimumSize(new Dimension(580, 440));
        frame.setSize(740, Math.min(760, GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds().height));
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        boolean resumeReady = false;
        for (ProfileForm form : new ProfileForm[]{local, cloud}) {
            if (Files.exists(form.path)) {
                try {
                    form.load(form.path);
                    if (form == current()) resumeReady = true;
                }
                catch (IOException | IllegalArgumentException e) { problem("读取配置失败 " + form.path, e); }
            }
        }
        Timer timer = new Timer(200, e -> logs.flush());
        Timer periodicCheck = new Timer(Math.toIntExact(TimeUnit.HOURS.toMillis(6)), e -> checkUpdate(false));
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) { timer.stop(); periodicCheck.stop(); }
        });
        timer.start();
        if (resume && resumeReady) apply(true);
        checkUpdate(false);
        periodicCheck.start();
    }

    private ProfileForm current() { return modes.getSelectedIndex() == 0 ? local : cloud; }

    private void selectMode() {
        ProfileForm form = current();
        ((CardLayout) forms.getLayout()).show(forms, form.role);
        file.setText("配置文件  " + form.path);
        file.setToolTipText(form.path.toString());
    }

    private void importProfile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("配置文件 (*.properties)", "properties"));
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        try {
            current().load(chooser.getSelectedFile().toPath());
            tabs.setSelectedIndex(0);
            status.setText("已导入，待保存");
        } catch (IOException | IllegalArgumentException e) { problem("导入失败", e); }
    }

    private void apply(boolean launch) {
        ProfileForm form = current();
        try {
            Properties values = form.values();
            Bridge service = new Bridge(form.role, new Settings(values), logs::append);
            if (launch && form.role.equals("cloud") && (values.getProperty("provider.url").contains("YOUR_COMPID")
                    || values.getProperty("provider.url").contains("YOUR_TOKEN")))
                throw new IllegalArgumentException("请在厂家地址中填写实际的 compid 和 token");
            form.save(values);
            status.setText("配置已保存");
            if (launch) startService(service);
        } catch (IOException | IllegalArgumentException e) { problem("请检查运行配置", e); }
    }

    private void startService(Bridge service) {
        active = service;
        setRunning(true);
        tabs.setSelectedIndex(1);
        status.setText("启动中");
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws IOException {
                service.run(() -> SwingUtilities.invokeLater(() -> {
                    if (active == service && stop.isEnabled()) status.setText("正在监听");
                }));
                return null;
            }
            @Override protected void done() {
                active = null;
                setRunning(false);
                status.setText("已停止");
                try { get(); }
                catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    String message = cause instanceof BindException ? "请检查监听地址和端口是否被占用" : cause.getMessage();
                    logs.append(Bridge.logLine("启动或运行失败  " + message));
                    status.setText("启动或运行失败");
                    if (!closing) JOptionPane.showMessageDialog(frame, message, "服务错误", JOptionPane.ERROR_MESSAGE);
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                if (restartCode != 0) System.exit(restartCode);
                if (closing) frame.dispose();
            }
        }.execute();
    }

    private void checkUpdate(boolean manual) {
        if (!update.isEnabled() || closing || restartCode != 0) return;
        update.setEnabled(false);
        versionStatus.setText("正在检查 GitHub 最新版本…");
        background(updates::latest, check -> {
            String summary = check.description(DesktopUpdates.CURRENT);
            versionStatus.setText(summary);
            if (check.upgrade().isEmpty()) {
                update.setEnabled(true);
                if (manual) JOptionPane.showMessageDialog(frame, summary, "版本检查", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            DesktopUpdates.Release release = check.upgrade().orElseThrow();
            if (!manual && release.version().equals(lastNotified)) {
                update.setEnabled(true);
                return;
            }
            lastNotified = release.version();
            String note = active == null ? "升级后会载入已保存的配置。" : "升级后会恢复当前服务。";
            Object[] choices = {"立即升级", "稍后"};
            int choice = JOptionPane.showOptionDialog(frame, summary + "。\n" + note, "发现新版本",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, choices, choices[0]);
            if (choice != 0) {
                update.setEnabled(true);
                return;
            }
            versionStatus.setText("正在下载 v" + release.version() + "…");
            background(() -> { updates.download(release); return release; }, installed -> {
                logs.append(Bridge.logLine("已校验升级包 v" + installed.version() + "，正在重启"));
                restartCode = DesktopLauncher.reopenCode(current() == cloud, active != null && stop.isEnabled());
                if (active == null) System.exit(restartCode);
                else stopService();
            }, error -> {
                versionStatus.setText(summary);
                updateError("下载升级包失败", error, true);
            });
        }, error -> {
            versionStatus.setText("版本检查失败，可点击“在线升级”重试");
            updateError("版本检查失败", error, manual);
        });
    }

    private void updateError(String title, Throwable cause, boolean notify) {
        update.setEnabled(true);
        logs.append(Bridge.logLine(title + "  " + cause.getMessage()));
        if (notify) problem(title, cause);
    }

    private <T> void background(Callable<T> task, Consumer<T> success, Consumer<Throwable> failure) {
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return task.call(); }
            @Override protected void done() {
                if (closing || !frame.isDisplayable()) return;
                try { success.accept(get()); }
                catch (ExecutionException e) { failure.accept(e.getCause()); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); failure.accept(e); }
            }
        }.execute();
    }

    private void stopService() {
        stop.setEnabled(false);
        status.setText("停止中");
        try { active.stop(); }
        catch (IOException e) { problem("停止失败", e); }
    }

    private void setRunning(boolean running) {
        modes.setEnabled(!running);
        current().setEditable(!running);
        load.setEnabled(!running);
        save.setEnabled(!running);
        start.setEnabled(!running);
        stop.setEnabled(running);
    }

    private void problem(String title, Throwable error) {
        JOptionPane.showMessageDialog(frame, error.getMessage(), title, JOptionPane.ERROR_MESSAGE);
    }
}
