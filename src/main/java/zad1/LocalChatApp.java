package zad1;
import com.rabbitmq.client.*;
import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;

public class LocalChatApp {

    private static final String HOST = "localhost";
    private Connection connection;
    private Channel channel;
    private String exchangeName; // Nazwa pokoju (Topic) jako RabbitMQ Exchange
    private String queueName;    // Unikalna kolejka dla tego konkretnego klienta
    private String username;

    // Elementy GUI
    private JFrame frame;
    private JTextArea chatArea;
    private JTextField messageField;
    private JButton sendButton;

    public static void main(String[] args) {
        // Uruchomienie aplikacji w wątku Swing
        SwingUtilities.invokeLater(() -> {
            try {
                new LocalChatApp().start();
            } catch (Exception e) {
                JOptionPane.showMessageDialog(null, "Błąd startu: " + e.getMessage(), "Błąd", JOptionPane.ERROR_MESSAGE);
                e.printStackTrace();
            }
        });
    }

    public void start() throws Exception {
        // 1. Ekran logowania (Okienko dialogowe na start)
        username = JOptionPane.showInputDialog(null, "Podaj swój nickname:", "Logowanie", JOptionPane.QUESTION_MESSAGE);
        if (username == null || username.trim().isEmpty()) {
            System.exit(0);
        }

        exchangeName = JOptionPane.showInputDialog(null, "Podaj nazwę pokoju (topic):", "Wybór pokoju", JOptionPane.QUESTION_MESSAGE);
        if (exchangeName == null || exchangeName.trim().isEmpty()) {
            System.exit(0);
        }

        // 2. Inicjalizacja połączenia z RabbitMQ
        initRabbitMQ();

        // 3. Budowanie interfejsu graficznego (Swing)
        setupGUI();

        // 4. Rozpoczęcie nasłuchiwania wiadomości
        startListening();
    }

    private void initRabbitMQ() throws IOException, TimeoutException {
        ConnectionFactory factory = new ConnectionFactory();
        factory.setHost(HOST);

        // Tworzymy połączenie i kanał
        connection = factory.newConnection();
        channel = connection.createChannel();

        // Deklarujemy Exchange typu fanout (każda wiadomość idzie do wszystkich subskrybentów pokoju)
        channel.exchangeDeclare(exchangeName, BuiltinExchangeType.FANOUT, true);

        // Tworzymy unikalną, tymczasową kolejkę dla tego użytkownika, która skasuje się po wyłączeniu programu
        queueName = channel.queueDeclare().getQueue();

        // Bindujemy (łączymy) naszą kolejkę z Exchangem pokoju
        channel.queueBind(queueName, exchangeName, "");
    }

    private void setupGUI() {
        frame = new JFrame("Chat - Pokój: " + exchangeName + " (" + username + ")");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setSize(500, 400);
        frame.setLayout(new BorderLayout());

        // Obszar tekstowy chatu (tylko do odczytu)
        chatArea = new JTextArea();
        chatArea.setEditable(false);
        chatArea.setLineWrap(true);
        JScrollPane scrollPane = new JScrollPane(chatArea);
        frame.add(scrollPane, BorderLayout.CENTER);

        // Panel dolny (pole tekstowe i przycisk)
        JPanel bottomPanel = new JPanel(new BorderLayout());
        messageField = new JTextField();
        sendButton = new JButton("Wyślij");

        bottomPanel.add(messageField, BorderLayout.CENTER);
        bottomPanel.add(sendButton, BorderLayout.EAST);
        frame.add(bottomPanel, BorderLayout.SOUTH);

        // Akcja wysyłania wiadomości po kliknięciu przycisku
        sendButton.addActionListener(e -> sendMessage());

        // Akcja wysyłania po wciśnięciu ENTER w polu tekstowym
        messageField.addActionListener(e -> sendMessage());

        // Reakcja na zamknięcie okna - czyszczenie zasobów RabbitMQ
        frame.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent windowEvent) {
                try {
                    if (channel != null && channel.isOpen()) channel.close();
                    if (connection != null && connection.isOpen()) connection.close();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        });

        frame.setLocationRelativeTo(null); // Centrowanie na ekranie
        frame.setVisible(true);
    }

    private void sendMessage() {
        String text = messageField.getText().trim();
        if (!text.isEmpty()) {
            // Formatujemy wiadomość: "Nick: Treść"
            String fullMessage = username + ": " + text;
            try {
                // Publikujemy na odpowiedni Exchange (pokój)
                channel.basicPublish(exchangeName, "", null, fullMessage.getBytes(StandardCharsets.UTF_8));
                messageField.setText(""); // Czyszczenie pola po wysłaniu
            } catch (IOException e) {
                chatArea.append("[SYSTEM]: Błąd podczas wysyłania wiadomości.\n");
                e.printStackTrace();
            }
        }
    }

    private void startListening() throws IOException {
        // Definiujemy co ma się stać, gdy przyjdzie wiadomość z kolejki
        DeliverCallback deliverCallback = (consumerTag, delivery) -> {
            String message = new String(delivery.getBody(), StandardCharsets.UTF_8);

            // Swing wymaga aktualizacji UI w specjalnym wątku
            SwingUtilities.invokeLater(() -> {
                chatArea.append(message + "\n");
                // Automatyczne przewijanie na dół
                chatArea.setCaretPosition(chatArea.getDocument().getLength());
            });
        };

        // Rejestrujemy konsumenta w naszej kolejce
        channel.basicConsume(queueName, true, deliverCallback, consumerTag -> {});
    }
}