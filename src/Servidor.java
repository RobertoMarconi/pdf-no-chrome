package br.marconi.pdfchrome;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/** Entrega um único arquivo, só para este aparelho, num caminho impossível de adivinhar. */
final class Servidor {
    private final ServerSocket escuta;
    private final String caminho;
    private final File arquivo;

    Servidor(File arquivo, String nome) throws IOException {
        this.arquivo = arquivo;
        byte[] b = new byte[24];
        new SecureRandom().nextBytes(b);
        StringBuilder s = new StringBuilder("/");
        for (byte x : b) s.append(String.format("%02x", x));
        caminho = s + "/" + URLEncoder.encode(nome, "UTF-8").replace("+", "%20");
        escuta = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(this::aceitar, "servidor-pdf");
        t.setDaemon(true);
        t.start();
    }

    String url() { return "http://127.0.0.1:" + escuta.getLocalPort() + caminho; }

    void fechar() { try { escuta.close(); } catch (IOException ignorado) { } }

    private void aceitar() {
        while (!escuta.isClosed()) {
            try {
                Socket s = escuta.accept();
                Thread t = new Thread(() -> atender(s));
                t.setDaemon(true);
                t.start();
            } catch (IOException e) { return; }
        }
    }

    private void atender(Socket s) {
        try (Socket c = s) {
            c.setSoTimeout(15000);
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.ISO_8859_1));
            String[] pedido = String.valueOf(r.readLine()).split(" ");
            String faixa = null, linha;
            while ((linha = r.readLine()) != null && !linha.isEmpty())
                if (linha.toLowerCase(java.util.Locale.ROOT).startsWith("range:")) faixa = linha.substring(6).trim();
            OutputStream o = c.getOutputStream();
            boolean head = pedido[0].equals("HEAD");
            if (pedido.length < 2 || !(head || pedido[0].equals("GET")) || !pedido[1].equals(caminho)) {
                o.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                return;
            }
            try (RandomAccessFile f = new RandomAccessFile(arquivo, "r")) {
                long total = f.length(), de = 0, ate = total - 1;
                boolean parcial = false;
                if (faixa != null && faixa.matches("bytes=(\\d{1,18}-\\d{0,18}|-\\d{1,18})")) {
                    String[] p = faixa.substring(6).split("-", 2);
                    if (p[0].isEmpty()) de = Math.max(0, total - Long.parseLong(p[1]));
                    else {
                        de = Long.parseLong(p[0]);
                        if (!p[1].isEmpty()) ate = Math.min(ate, Long.parseLong(p[1]));
                    }
                    if (de > ate) {
                        o.write(("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + total
                                + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        return;
                    }
                    parcial = true;
                }
                long resta = ate - de + 1;
                o.write(((parcial ? "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + de + "-" + ate + "/" + total + "\r\n" : "HTTP/1.1 200 OK\r\n")
                        + "Content-Type: application/pdf\r\nContent-Disposition: inline\r\nAccept-Ranges: bytes\r\n"
                        + "Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\n"
                        + "Content-Length: " + resta + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                if (head) return;
                f.seek(de);
                byte[] b = new byte[65536];
                int n;
                while (resta > 0 && (n = f.read(b, 0, (int) Math.min(b.length, resta))) > 0) { o.write(b, 0, n); resta -= n; }
                o.flush();
            }
        } catch (IOException | RuntimeException ignorado) { }
    }
}
