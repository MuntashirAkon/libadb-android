// SPDX-License-Identifier: GPL-3.0-or-later OR Apache-2.0

package io.github.muntashirakon.adb.testapp;

import android.app.Application;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.io.BufferedReader;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.LocalServices;
import io.github.muntashirakon.adb.android.AdbMdns;
import io.github.muntashirakon.adb.android.AndroidUtils;

public class MainViewModel extends AndroidViewModel {
    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private final MutableLiveData<Boolean> connectAdb = new MutableLiveData<>();
    private final MutableLiveData<Boolean> pairAdb = new MutableLiveData<>();
    private final MutableLiveData<Boolean> askPairAdb = new MutableLiveData<>();
    private final MutableLiveData<CharSequence> commandOutput = new MutableLiveData<>();
    private final MutableLiveData<String> inlineShellOutput = new MutableLiveData<>();
    private final MutableLiveData<String> fileTransferResult = new MutableLiveData<>();
    private final MutableLiveData<Integer> pairingPort = new MutableLiveData<>();

    @Nullable
    private AdbStream adbShellStream;

    public MainViewModel(@NonNull Application application) {
        super(application);
    }

    public LiveData<Boolean> watchConnectAdb() {
        return connectAdb;
    }

    public LiveData<Boolean> watchPairAdb() {
        return pairAdb;
    }

    public LiveData<Boolean> watchAskPairAdb() {
        return askPairAdb;
    }

    public LiveData<CharSequence> watchCommandOutput() {
        return commandOutput;
    }

    public LiveData<String> watchInlineShellOutput() {
        return inlineShellOutput;
    }

    public LiveData<String> watchFileTransferResult() {
        return fileTransferResult;
    }

    public LiveData<Integer> watchPairingPort() {
        return pairingPort;
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        executor.submit(() -> {
            try {
                if (adbShellStream != null) {
                    adbShellStream.close();
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
            try {
                AdbConnectionManager.getInstance(getApplication()).close();
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        executor.shutdown();
    }

    public void connect(int port) {
        executor.submit(() -> {
            try {
                AbsAdbConnectionManager manager = AdbConnectionManager.getInstance(getApplication());
                boolean connectionStatus;
                try {
                    connectionStatus = manager.connect(AndroidUtils.getHostIpAddress(getApplication()), port);
                } catch (Throwable th) {
                    th.printStackTrace();
                    connectionStatus = false;
                }
                connectAdb.postValue(connectionStatus);
            } catch (Throwable th) {
                th.printStackTrace();
                connectAdb.postValue(false);
            }
        });
    }

    public void autoConnect() {
        executor.submit(this::autoConnectInternal);
    }

    public void disconnect() {
        executor.submit(() -> {
            try {
                AbsAdbConnectionManager manager = AdbConnectionManager.getInstance(getApplication());
                manager.disconnect();
                connectAdb.postValue(false);
            } catch (Throwable th) {
                th.printStackTrace();
                connectAdb.postValue(true);
            }
        });
    }

    public void getPairingPort() {
        executor.submit(() -> {
            AtomicInteger atomicPort = new AtomicInteger(-1);
            CountDownLatch resolveHostAndPort = new CountDownLatch(1);

            AdbMdns adbMdns = new AdbMdns(getApplication(), AdbMdns.SERVICE_TYPE_TLS_PAIRING, (hostAddress, port) -> {
                atomicPort.set(port);
                resolveHostAndPort.countDown();
            });
            adbMdns.start();

            try {
                if (!resolveHostAndPort.await(1, TimeUnit.MINUTES)) {
                    return;
                }
            } catch (InterruptedException ignore) {
            } finally {
                adbMdns.stop();
            }

            pairingPort.postValue(atomicPort.get());
        });
    }

    public void pair(int port, String pairingCode) {
        executor.submit(() -> {
            try {
                boolean pairingStatus;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    AbsAdbConnectionManager manager = AdbConnectionManager.getInstance(getApplication());
                    pairingStatus = manager.pair(AndroidUtils.getHostIpAddress(getApplication()), port, pairingCode);
                } else pairingStatus = false;
                pairAdb.postValue(pairingStatus);
                autoConnectInternal();
            } catch (Throwable th) {
                th.printStackTrace();
                pairAdb.postValue(false);
            }
        });
    }

    @WorkerThread
    private void autoConnectInternal() {
        try {
            AbsAdbConnectionManager manager = AdbConnectionManager.getInstance(getApplication());
            boolean connected = false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    connected = manager.autoConnect(getApplication(), 5000);
                } catch (AdbPairingRequiredException e) {
                    askPairAdb.postValue(true);
                    return;
                } catch (Throwable th) {
                    th.printStackTrace();
                }
            }
            if (!connected) {
                connected = manager.connect(5555);
            }
            if (connected) {
                connectAdb.postValue(true);
            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
    }

    private volatile boolean clearEnabled;
    private final Runnable outputGenerator = () -> {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(adbShellStream.openInputStream()))) {
            StringBuilder sb = new StringBuilder();
            String s;
            while ((s = reader.readLine()) != null) {
                if (clearEnabled) {
                    sb.delete(0, sb.length());
                    clearEnabled = false;
                }
                sb.append(s).append("\n");
                commandOutput.postValue(sb);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    };

    public void execute(String command) {
        executor.submit(() -> {
            try {
                if (adbShellStream == null || adbShellStream.isClosed()) {
                    AbsAdbConnectionManager manager = AdbConnectionManager.getInstance(getApplication());
                    adbShellStream = manager.openStream(LocalServices.SHELL);
                    new Thread(outputGenerator).start();
                }
                if (command.equals("clear")) {
                    clearEnabled = true;
                }
                try (OutputStream os = adbShellStream.openOutputStream()) {
                    os.write(String.format("%1$s\n", command).getBytes(StandardCharsets.UTF_8));
                    os.flush();
                    os.write("\n".getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception e) {
                e.printStackTrace();
                commandOutput.postValue(e.toString());
            }
        });
    }

    public void executeInline(String command) {
        inlineShellOutput.setValue(null);
        executor.submit(() -> {
            try {
                AbsAdbConnectionManager manager = AdbConnectionManager.getInstance(getApplication());
                StringBuilder output = new StringBuilder();
                try (AdbStream stream = manager.openStream("shell:" + command);
                     InputStream inputStream = stream.openInputStream()) {
                    byte[] buffer = new byte[4096];
                    int count;
                    while ((count = inputStream.read(buffer)) != -1) {
                        output.append(new String(buffer, 0, count, StandardCharsets.UTF_8));
                    }
                }
                inlineShellOutput.postValue(output.toString());
            } catch (Exception e) {
                e.printStackTrace();
                inlineShellOutput.postValue(e.toString());
            }
        });
    }

    public void pushFile(Uri sourceUri, String remotePath) {
        executor.submit(() -> {
            try {
                AbsAdbConnectionManager manager = AdbConnectionManager.getInstance(getApplication());
                try (InputStream source = getApplication().getContentResolver().openInputStream(sourceUri);
                     AdbStream stream = manager.openStream(LocalServices.SYNC)) {
                    if (source == null) {
                        throw new IOException("Unable to open selected file.");
                    }
                    OutputStream output = stream.openOutputStream();
                    InputStream response = stream.openInputStream();
                    writeSyncRequest(output, "SEND", remotePath + ",0644");
                    byte[] buffer = new byte[64 * 1024];
                    int count;
                    while ((count = source.read(buffer)) != -1) {
                        if (count == 0) continue;
                        writeSyncData(output, buffer, count);
                    }
                    writeSyncIdAndInt(output, "DONE", (int) (System.currentTimeMillis() / 1000L));
                    readSyncStatus(response);
                }
                fileTransferResult.postValue(getApplication().getString(R.string.file_transfer_succeeded));
            } catch (Exception e) {
                e.printStackTrace();
                fileTransferResult.postValue(getApplication().getString(R.string.file_transfer_failed,
                        errorMessage(e)));
            }
        });
    }

    public void pullFile(String remotePath, Uri destinationUri) {
        executor.submit(() -> {
            try {
                AbsAdbConnectionManager manager = AdbConnectionManager.getInstance(getApplication());
                try (AdbStream stream = manager.openStream(LocalServices.SYNC);
                     OutputStream destination = getApplication().getContentResolver()
                             .openOutputStream(destinationUri, "wt")) {
                    if (destination == null) {
                        throw new IOException("Unable to open destination file.");
                    }
                    OutputStream request = stream.openOutputStream();
                    InputStream response = stream.openInputStream();
                    writeSyncRequest(request, "RECV", remotePath);
                    byte[] idBytes = new byte[4];
                    while (true) {
                        readFully(response, idBytes, 0, idBytes.length);
                        String id = new String(idBytes, StandardCharsets.US_ASCII);
                        if ("DATA".equals(id)) {
                            int length = readIntLE(response);
                            if (length < 0 || length > 64 * 1024) {
                                throw new IOException("Invalid SYNC data length: " + length);
                            }
                            byte[] buffer = new byte[length];
                            readFully(response, buffer, 0, length);
                            destination.write(buffer);
                        } else if ("DONE".equals(id)) {
                            readIntLE(response); // Modification time.
                            break;
                        } else if ("FAIL".equals(id)) {
                            throw readSyncFailure(response);
                        } else {
                            throw new IOException("Unexpected SYNC response: " + id);
                        }
                    }
                }
                fileTransferResult.postValue(getApplication().getString(R.string.file_transfer_succeeded));
            } catch (Exception e) {
                e.printStackTrace();
                fileTransferResult.postValue(getApplication().getString(R.string.file_transfer_failed,
                        errorMessage(e)));
            }
        });
    }

    private static void writeSyncRequest(OutputStream output, String id, String path) throws IOException {
        byte[] pathBytes = path.getBytes(StandardCharsets.UTF_8);
        ByteBuffer request = ByteBuffer.allocate(8 + pathBytes.length).order(ByteOrder.LITTLE_ENDIAN);
        request.put(id.getBytes(StandardCharsets.US_ASCII));
        request.putInt(pathBytes.length);
        request.put(pathBytes);
        output.write(request.array());
    }

    private static void writeSyncData(OutputStream output, byte[] data, int length) throws IOException {
        ByteBuffer chunk = ByteBuffer.allocate(8 + length).order(ByteOrder.LITTLE_ENDIAN);
        chunk.put("DATA".getBytes(StandardCharsets.US_ASCII));
        chunk.putInt(length);
        chunk.put(data, 0, length);
        output.write(chunk.array());
    }

    private static void writeSyncIdAndInt(OutputStream output, String id, int value) throws IOException {
        ByteBuffer request = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        request.put(id.getBytes(StandardCharsets.US_ASCII));
        request.putInt(value);
        output.write(request.array());
    }

    private static void readSyncStatus(InputStream input) throws IOException {
        byte[] idBytes = new byte[4];
        readFully(input, idBytes, 0, idBytes.length);
        String id = new String(idBytes, StandardCharsets.US_ASCII);
        if ("OKAY".equals(id)) {
            return;
        }
        if ("FAIL".equals(id)) {
            throw readSyncFailure(input);
        }
        throw new IOException("Unexpected SYNC response: " + id);
    }

    private static IOException readSyncFailure(InputStream input) throws IOException {
        int length = readIntLE(input);
        if (length < 0 || length > 1024 * 1024) {
            throw new IOException("Invalid SYNC failure message length: " + length);
        }
        byte[] message = new byte[length];
        readFully(input, message, 0, length);
        return new IOException(new String(message, StandardCharsets.UTF_8));
    }

    private static int readIntLE(InputStream input) throws IOException {
        byte[] value = new byte[4];
        readFully(input, value, 0, value.length);
        return ByteBuffer.wrap(value).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }

    private static void readFully(InputStream input, byte[] buffer, int offset, int length) throws IOException {
        int remaining = length;
        while (remaining > 0) {
            int count = input.read(buffer, offset, remaining);
            if (count < 0) {
                throw new EOFException("Unexpected end of SYNC stream.");
            }
            if (count == 0) continue;
            offset += count;
            remaining -= count;
        }
    }

    private static String errorMessage(Exception e) {
        String message = e.getMessage();
        return message == null || message.isEmpty() ? e.toString() : message;
    }
}
