import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** One line of UTF 8 text per request and reply, with tabs between fields. */
final class Wire implements Closeable {
    static final int ER_PORT = 53030;
    static final int TRIAGE_PORT = 53031;

    private final Socket socket;
    private final BufferedReader input;
    private final BufferedWriter output;

    Wire(Socket socket) throws IOException {
        this.socket = socket;
        input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        output = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
    }

    static ServerSocket listen(int port) throws IOException {
        ServerSocket listener = new ServerSocket();
        try {
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            return listener;
        } catch (IOException error) {
            listener.close();
            throw error;
        }
    }

    static Wire connect(int port) throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 3000);
            return new Wire(socket);
        } catch (IOException error) {
            socket.close();
            throw error;
        }
    }

    static String patientRequest(String command, Patient patient) {
        return String.join("\t", command, patient.name(), patient.birthDate().toString(),
                patient.condition().label);
    }

    static Patient patient(String[] fields) {
        requireFields(fields, 4);
        return Patient.parse(fields[1], fields[2], fields[3]);
    }

    static long id(String[] fields) {
        requireFields(fields, 2);
        return Long.parseLong(fields[1]);
    }

    static void requireFields(String[] fields, int count) {
        if (fields.length != count) {
            throw new IllegalArgumentException("Incorrect number of request fields");
        }
    }

    /** A newline ends the message. Tabs separate fields, including any empty fields. */
    String[] receive() throws IOException {
        String line = input.readLine();
        return line == null ? null : line.split("\t", -1);
    }

    void send(String line) throws IOException {
        output.write(line);
        output.newLine();
        // The peer may already be waiting for this line before it can send a reply.
        output.flush();
    }

    /** Keep the reply paired with its request when triage nurses share a connection. */
    synchronized String request(String line) throws IOException {
        send(line);
        String reply = input.readLine();
        if (reply == null) {
            throw new EOFException("Server closed the connection before replying");
        }
        if (reply.startsWith("ERROR\t")) {
            throw new IOException(reply.substring(6));
        }
        return reply;
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
