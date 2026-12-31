package com.autocall.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class AppLog {
    private static final String LOG_TAG = "AutoCall";
    private static final String LOG_FILE_NAME = "autocall.log";
    private static final long MAX_LOG_BYTES = 2L * 1024L * 1024L;
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private AppLog() {
    }

    static void write(Context context, String line) {
        File logDirectory = new File(context.getApplicationContext().getFilesDir(), "logs");
        WRITER.execute(() -> {
            try {
                if (!logDirectory.exists() && !logDirectory.mkdirs()) {
                    throw new IOException("Unable to create the internal log directory");
                }
                File logFile = new File(logDirectory, LOG_FILE_NAME);
                byte[] entry = (timestamp() + "  " + line + System.lineSeparator())
                        .getBytes(StandardCharsets.UTF_8);
                rotateIfNeeded(logFile, entry.length);
                try (FileOutputStream output = new FileOutputStream(logFile, true)) {
                    output.write(entry);
                }
            } catch (IOException exception) {
                Log.e(LOG_TAG, "Unable to write diagnostic log", exception);
            }
        });
    }

    static void export(Context context, ExportCallback callback) {
        File filesDirectory = context.getApplicationContext().getFilesDir();
        WRITER.execute(() -> {
            try {
                File logDirectory = new File(filesDirectory, "logs");
                File exportDirectory = new File(filesDirectory, "exports");
                if (!exportDirectory.exists() && !exportDirectory.mkdirs()) {
                    throw new IOException("Unable to create the internal export directory");
                }

                String exportName = "autocall-log-"
                        + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault())
                                .format(new Date())
                        + ".txt";
                File exportFile = new File(exportDirectory, exportName);
                try (FileOutputStream output = new FileOutputStream(exportFile, false)) {
                    appendLogFile(new File(logDirectory, LOG_FILE_NAME + ".1"), output);
                    appendLogFile(new File(logDirectory, LOG_FILE_NAME), output);
                }
                MAIN_HANDLER.post(() -> callback.onSuccess(exportFile));
            } catch (IOException exception) {
                MAIN_HANDLER.post(() -> callback.onFailure(exception));
            }
        });
    }

    private static void rotateIfNeeded(File logFile, int entryLength) throws IOException {
        if (!logFile.exists() || logFile.length() + entryLength <= MAX_LOG_BYTES) {
            return;
        }

        File previousLog = new File(logFile.getParentFile(), LOG_FILE_NAME + ".1");
        if (previousLog.exists() && !previousLog.delete()) {
            throw new IOException("Unable to remove the previous diagnostic log");
        }
        if (!logFile.renameTo(previousLog)) {
            throw new IOException("Unable to rotate the diagnostic log");
        }
    }

    private static void appendLogFile(File source, FileOutputStream output) throws IOException {
        if (!source.isFile()) {
            return;
        }
        try (FileInputStream input = new FileInputStream(source)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
        }
    }

    private static String timestamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
                .format(new Date());
    }

    interface ExportCallback {
        void onSuccess(File file);

        void onFailure(IOException exception);
    }
}
