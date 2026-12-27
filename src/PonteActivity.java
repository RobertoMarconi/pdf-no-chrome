package br.marconi.pdfchrome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Recebe o PDF, oferece-o ao Chrome em 127.0.0.1 e some quando a guia é fechada. */
public class PonteActivity extends Activity {
    private Servidor servidor;
    private File copia;
    private boolean abriu, saiu;

    @Override protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        if (estado != null) { finish(); return; }
        Intent i = getIntent();
        Uri u = Intent.ACTION_SEND.equals(i.getAction()) ? i.getParcelableExtra(Intent.EXTRA_STREAM) : i.getData();
        // Só content:, nunca file: para ninguém usar a ponte para ler arquivos internos.
        if (u == null || !"content".equals(u.getScheme())) { avisar("Não consegui ler este PDF."); return; }
        new Thread(() -> preparar(u)).start();
    }

    private void preparar(Uri u) {
        try {
            File dir = new File(getCacheDir(), "pdf");
            dir.mkdirs();
            File[] velhos = dir.listFiles();
            long limite = System.currentTimeMillis() - 24L * 3600 * 1000;
            if (velhos != null) for (File v : velhos) if (v.lastModified() < limite) v.delete();
            copia = File.createTempFile("doc", ".pdf", dir);
            try (InputStream in = getContentResolver().openInputStream(u); OutputStream out = new FileOutputStream(copia)) { android.os.FileUtils.copy(in, out); }
            if (copia.length() == 0) throw new java.io.IOException("vazio");
            servidor = new Servidor(copia, nome(u));
            runOnUiThread(this::abrir);
        } catch (Exception e) {
            runOnUiThread(() -> avisar("Não consegui ler este PDF."));
        }
    }

    private String nome(Uri u) {
        String n = null;
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) n = c.getString(0);
        } catch (RuntimeException ignorado) { }
        if (n == null || n.isBlank()) n = "documento";
        n = n.replaceAll("[\\\\/\\p{Cntrl}]", "_");
        return n.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf") ? n : n + ".pdf";
    }

    private void abrir() {
        if (isFinishing() || isDestroyed()) return;
        // O extra SESSION, mesmo nulo, é o que pede uma guia simplificada (Custom Tab).
        Bundle b = new Bundle();
        b.putBinder("android.support.customtabs.extra.SESSION", null);
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(servidor.url())).setPackage("com.android.chrome").putExtras(b)
                .putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1);
        try { startActivity(i); abriu = true; } catch (ActivityNotFoundException e) { avisar("O Chrome não está instalado ou está desativado."); }
    }

    private void avisar(String texto) { Toast.makeText(this, texto, Toast.LENGTH_LONG).show(); finish(); }

    @Override protected void onStop() { super.onStop(); if (abriu) saiu = true; }
    // Voltou do Chrome: a guia foi fechada, então a ponte sai da frente.
    @Override protected void onResume() { super.onResume(); if (abriu && saiu) finish(); }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (servidor != null) servidor.fechar();
        if (copia != null) copia.delete();
    }
}
