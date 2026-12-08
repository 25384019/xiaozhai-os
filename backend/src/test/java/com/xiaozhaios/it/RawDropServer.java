package com.xiaozhaios.it;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * 原始 socket 假「上游模型」服务：用于模拟**真实网络中断**（不是应用层主动取消）。
 *
 * <p>行为：接受一个连接 → 读完 HTTP 请求头 → 用 chunked 之外的「Connection: close」流式回几帧
 * SSE → 然后设置 SO_LINGER=0 并直接 close，向客户端发 RST，制造真正的传输层断连。</p>
 *
 * <p>这样被测的 {@code OpenAiCompatibleProvider} 在读取响应体时会遇到 IOException（premature EOF /
 * connection reset），与「上游网络中途断开」一致，而不是收到干净的 [DONE]。</p>
 */
public final class RawDropServer implements AutoCloseable {

    private final ServerSocket serverSocket;
    private final Thread acceptor;

    public RawDropServer() {
        try {
            serverSocket = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        } catch (IOException e) {
            throw new IllegalStateException("无法启动原始断流服务", e);
        }
        acceptor = new Thread(this::serve, "raw-drop-server");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port();
    }

    private void serve() {
        while (!serverSocket.isClosed()) {
            try (Socket socket = serverSocket.accept()) {
                readHeaders(socket.getInputStream());
                OutputStream out = socket.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\n"
                        + "Content-Type: text/event-stream\r\n"
                        + "Cache-Control: no-cache\r\n"
                        + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.write(("data: " + frame("断网前的第一段") + "\n\n").getBytes(StandardCharsets.UTF_8));
                out.write(("data: " + frame("断网前的第二段") + "\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
                // 关键：先让客户端把已发出的分片读进用户态（否则 RST 会丢弃内核接收缓冲里未读的数据，
                // 客户端拿到的正文就是空的）。等一小会儿再 RST，才能真实模拟「半段已到达、随后连接被重置」。
                try {
                    Thread.sleep(600L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                // RST：把 SO_LINGER 设为 0，close 时直接发 RST，客户端后续读取抛 IOException（连接被重置）
                socket.setSoLinger(true, 0);
                // try-with-resources 会 close → 触发 RST
            } catch (IOException ignored) {
                // 单连接失败不影响其它连接
            }
        }
    }

    private static void readHeaders(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int prev = 0;
        int cur;
        while ((cur = in.read()) != -1) {
            sb.append((char) cur);
            if (prev == '\r' && cur == '\n' && sb.toString().endsWith("\r\n\r\n")) {
                break;
            }
            prev = cur;
        }
    }

    private static String frame(String text) {
        return "{\"id\":\"chatcmpl-rawdrop\",\"object\":\"chat.completion.chunk\","
                + "\"choices\":[{\"index\":0,\"delta\":{\"content\":\"" + text + "\"}}]}";
    }

    @Override
    public void close() {
        try {
            serverSocket.close();
        } catch (IOException ignored) {
        }
    }
}
