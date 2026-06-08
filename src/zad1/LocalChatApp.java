package zad1;
import com.rabbitmq.client.*;
import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeoutException;

public class LocalChatApp {

    private static final String HOST = "localhost";
    private static final String[] AVAILABLE_ROOMS = {
            "ogólny", "techniczny", "offtopic", "projektowy", "losowy"
    };

    private Connection connection;
    private Channel channel;
    private String exchangeName;
    private String presenceExchange;
    private String privateQueueName;
    private String groupQueueName;
    private String presenceQueueName;
    private String username;
    private volatile long lastAnnounceTime = 0;

    private final Set<String> onlineUsers = Collections.synchronizedSet(new TreeSet<>());

    private JFrame frame;
    private JTextArea chatArea;
    private JTextField messageField;
    private JButton sendButton;
    private JButton sendPrivateButton;
    private DefaultListModel<String> userListModel;
    private JList<String> userList;

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                new LocalChatApp().start();
            } catch (Exception e) {
                JOptionPane.showMessageDialog(null,
                        "Błąd startu: " + e.getMessage(), "Błąd", JOptionPane.ERROR_MESSAGE);
            }
        });
    }

    public void start() throws Exception {
        username = JOptionPane.showInputDialog(null, "Podaj swój nickname:", "Logowanie", JOptionPane.QUESTION_MESSAGE);
        if (username == null || username.trim().isEmpty()) System.exit(0);
        username = username.trim();

        String selectedRoom = (String) JOptionPane.showInputDialog(
                null, "Wybierz pokój lub wpisz własną nazwę:", "Wybór pokoju",
                JOptionPane.QUESTION_MESSAGE, null, AVAILABLE_ROOMS, AVAILABLE_ROOMS[0]);

        if (selectedRoom == null) {
            selectedRoom = JOptionPane.showInputDialog(null, "Podaj nazwę pokoju:", "Własny pokój", JOptionPane.QUESTION_MESSAGE);
            if (selectedRoom == null || selectedRoom.trim().isEmpty()) System.exit(0);
        }
        exchangeName = selectedRoom.trim();

        initRabbitMQ();
        setupGUI();
        startListening();
        announcePresence("JOIN");
    }

    private void initRabbitMQ() throws IOException, TimeoutException {
        ConnectionFactory factory = new ConnectionFactory();
        factory.setHost(HOST);
        connection = factory.newConnection();
        channel = connection.createChannel();

        channel.exchangeDeclare(exchangeName, BuiltinExchangeType.FANOUT, true);
        groupQueueName = channel.queueDeclare().getQueue();
        channel.queueBind(groupQueueName, exchangeName, "");

        presenceExchange = exchangeName + ".presence";
        channel.exchangeDeclare(presenceExchange, BuiltinExchangeType.FANOUT, true);
        presenceQueueName = channel.queueDeclare().getQueue();
        channel.queueBind(presenceQueueName, presenceExchange, "");

        privateQueueName = "private." + exchangeName + "." + username;
        channel.queueDeclare(privateQueueName, false, false, true, null);
    }

    private void setupGUI() {
        frame = new JFrame("Chat – Pokój: " + exchangeName + "  (" + username + ")");
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.setSize(700, 500);
        frame.setLayout(new BorderLayout(5, 5));

        JPanel topPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 5, 3));
        JButton addUserButton = new JButton("＋ Nowy użytkownik");
        addUserButton.addActionListener(e -> launchNewInstance());
        topPanel.add(addUserButton);
        frame.add(topPanel, BorderLayout.NORTH);

        chatArea = new JTextArea();
        chatArea.setEditable(false);
        chatArea.setLineWrap(true);
        chatArea.setWrapStyleWord(true);

        userListModel = new DefaultListModel<>();
        userList = new JList<>(userListModel);
        userList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane userScroll = new JScrollPane(userList);
        userScroll.setBorder(BorderFactory.createTitledBorder("Online"));

        JSplitPane splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(chatArea), userScroll);
        splitPane.setResizeWeight(0.78);
        frame.add(splitPane, BorderLayout.CENTER);

        messageField = new JTextField();
        sendButton = new JButton("Wyślij");
        sendPrivateButton = new JButton("Prywatna ▶");
        sendPrivateButton.setToolTipText("Zaznacz użytkownika na liście, wpisz wiadomość i kliknij");

        JPanel btnPanel = new JPanel(new GridLayout(1, 2, 4, 0));
        btnPanel.add(sendButton);
        btnPanel.add(sendPrivateButton);

        JPanel bottomPanel = new JPanel(new BorderLayout(4, 0));
        bottomPanel.add(messageField, BorderLayout.CENTER);
        bottomPanel.add(btnPanel, BorderLayout.EAST);
        frame.add(bottomPanel, BorderLayout.SOUTH);

        sendButton.addActionListener(e -> sendGroupMessage());
        messageField.addActionListener(e -> sendGroupMessage());
        sendPrivateButton.addActionListener(e -> sendPrivateMessage());

        frame.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                closeApp();
            }
        });

        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    private void sendGroupMessage() {
        String text = messageField.getText().trim();
        if (text.isEmpty()) return;
        try {
            channel.basicPublish(exchangeName, "", null,
                    ("GROUP|" + username + "|" + text).getBytes(StandardCharsets.UTF_8));
            messageField.setText("");
        } catch (IOException e) {
            appendToChat("[SYSTEM] Błąd wysyłania wiadomości.");
        }
    }

    private void sendPrivateMessage() {
        String target = userList.getSelectedValue();
        if (target == null) {
            JOptionPane.showMessageDialog(frame, "Wybierz użytkownika z listy.", "Brak odbiorcy", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (target.equals(username)) {
            JOptionPane.showMessageDialog(frame, "Nie możesz napisać prywatnie do siebie.", "Błąd", JOptionPane.WARNING_MESSAGE);
            return;
        }
        String text = messageField.getText().trim();
        if (text.isEmpty()) return;

        try {
            String targetQueue = "private." + exchangeName + "." + target;
            channel.basicPublish("", targetQueue, null,
                    ("PRIVATE|" + username + "|" + text).getBytes(StandardCharsets.UTF_8));
            appendToChat("[PRYWATNA → " + target + "] " + text);
            messageField.setText("");
        } catch (IOException e) {
            appendToChat("[SYSTEM] Nie udało się wysłać do " + target + ".");
        }
    }

    private void startListening() throws IOException {
        channel.basicConsume(groupQueueName, true, (tag, delivery) -> {
            String[] parts = new String(delivery.getBody(), StandardCharsets.UTF_8).split("\\|", 3);
            if (parts.length == 3 && "GROUP".equals(parts[0])) {
                String nick = parts[1], text = parts[2];
                SwingUtilities.invokeLater(() -> appendToChat("[POKÓJ] " + nick + ": " + text));
            }
        }, t -> {});

        channel.basicConsume(privateQueueName, true, (tag, delivery) -> {
            String[] parts = new String(delivery.getBody(), StandardCharsets.UTF_8).split("\\|", 3);
            if (parts.length == 3 && "PRIVATE".equals(parts[0])) {
                String sender = parts[1], text = parts[2];
                SwingUtilities.invokeLater(() -> appendToChat("[PRYWATNA ← " + sender + "] " + text));
            }
        }, t -> {});

        channel.basicConsume(presenceQueueName, true, (tag, delivery) -> {
            String[] parts = new String(delivery.getBody(), StandardCharsets.UTF_8).split("\\|", 2);
            if (parts.length != 2) return;
            String type = parts[0], nick = parts[1];

            SwingUtilities.invokeLater(() -> {
                switch (type) {
                    case "JOIN" -> {
                        if (onlineUsers.add(nick)) {
                            refreshUserList();
                            appendToChat("[SYSTEM] " + nick + " dołączył do pokoju.");
                        }
                        if (!nick.equals(username)) {
                            long now = System.currentTimeMillis();
                            if (now - lastAnnounceTime > 500) {
                                lastAnnounceTime = now;
                                announcePresence("JOIN");
                            }
                        }
                    }
                    case "LEAVE" -> {
                        if (onlineUsers.remove(nick)) {
                            refreshUserList();
                            appendToChat("[SYSTEM] " + nick + " opuścił pokój.");
                        }
                    }
                }
            });
        }, t -> {});
    }

    private void announcePresence(String type) {
        try {
            channel.basicPublish(presenceExchange, "", null,
                    (type + "|" + username).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private void refreshUserList() {
        userListModel.clear();
        synchronized (onlineUsers) {
            onlineUsers.forEach(userListModel::addElement);
        }
    }

    private void appendToChat(String msg) {
        chatArea.append(msg + "\n");
        chatArea.setCaretPosition(chatArea.getDocument().getLength());
    }

    private void closeApp() {
        announcePresence("LEAVE");
        try { Thread.sleep(300); } catch (InterruptedException ignored) {}
        try {
            if (channel != null && channel.isOpen()) channel.close();
            if (connection != null && connection.isOpen()) connection.close();
        } catch (Exception e) {
            e.printStackTrace();
        }
        System.exit(0);
    }

    private void launchNewInstance() {
        try {
            String jarPath = new java.io.File(
                    LocalChatApp.class.getProtectionDomain().getCodeSource().getLocation().toURI()
            ).getAbsolutePath();
            new ProcessBuilder("java", "-jar", jarPath).inheritIO().start();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(frame,
                    "Nie udało się uruchomić nowej instancji:\n" + e.getMessage(), "Błąd", JOptionPane.ERROR_MESSAGE);
        }
    }
}