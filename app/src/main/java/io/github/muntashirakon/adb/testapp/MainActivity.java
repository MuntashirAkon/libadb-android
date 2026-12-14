// SPDX-License-Identifier: GPL-3.0-or-later OR Apache-2.0

package io.github.muntashirakon.adb.testapp;

import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.content.Intent;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatEditText;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.Objects;

public class MainActivity extends AppCompatActivity {
    private static final int DEFAULT_PORT_ADDRESS = 5555;

    private MenuItem connectAdbMenu;
    private MenuItem disconnectAdbMenu;
    private MenuItem pairAdbMenu;
    private MainViewModel viewModel;
    private boolean connected = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        setSupportActionBar(findViewById(R.id.toolbar));
        viewModel = new ViewModelProvider((App) getApplication(),
                ViewModelProvider.AndroidViewModelFactory.getInstance(getApplication()))
                .get(MainViewModel.class);
        findViewById(R.id.inline_shell_button).setOnClickListener(v -> inlineShell());
        findViewById(R.id.shell_button).setOnClickListener(v ->
                startActivity(new Intent(this, ShellActivity.class)));
        init();
    }

    private void init() {
        // Observers
        viewModel.watchConnectAdb().observe(this, isConnected -> {
            connected = isConnected;
            checkMenus();
            if (isConnected) {
                Toast.makeText(this, getString(R.string.connected_to_adb), Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, getString(R.string.disconnected_from_adb), Toast.LENGTH_SHORT).show();
            }
        });
        viewModel.watchPairAdb().observe(this, isPaired -> {
            if (isPaired) {
                Toast.makeText(this, getString(R.string.pairing_successful), Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, getString(R.string.pairing_failed), Toast.LENGTH_SHORT).show();
            }
        });
        viewModel.watchAskPairAdb().observe(this, displayDialog -> {
            if (displayDialog) {
                pairAdb();
            }
        });
        viewModel.watchInlineShellOutput().observe(this, output -> {
            if (output != null) {
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.command_output)
                        .setMessage(output.isEmpty() ? getString(R.string.no_output) : output)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            }
        });

        // Try auto-connecting
        viewModel.autoConnect();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.actions_main, menu);
        connectAdbMenu = menu.findItem(R.id.action_connect);
        disconnectAdbMenu = menu.findItem(R.id.action_disconnect);
        pairAdbMenu = menu.findItem(R.id.action_pair);
        return super.onCreateOptionsMenu(menu);
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        if (pairAdbMenu != null) {
            pairAdbMenu.setEnabled(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R);
            pairAdbMenu.setVisible(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R);
        }
        checkMenus();
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_connect) {
            connectAdb();
            return true;
        }
        if (id == R.id.action_disconnect) {
            connectAdb();
            return true;
        }
        if (id == R.id.action_pair) {
            pairAdb();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void checkMenus() {
        if (connectAdbMenu != null) {
            connectAdbMenu.setEnabled(!connected);
            connectAdbMenu.setVisible(!connected);
        }
        if (disconnectAdbMenu != null) {
            disconnectAdbMenu.setEnabled(connected);
            disconnectAdbMenu.setVisible(connected);
        }
    }

    private void connectAdb() {
        if (connected) {
            viewModel.disconnect();
            return;
        }
        AppCompatEditText editText = new AppCompatEditText(this);
        editText.setInputType(InputType.TYPE_CLASS_NUMBER);
        editText.setText(String.valueOf(DEFAULT_PORT_ADDRESS));
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.connect_adb)
                .setView(editText)
                .setPositiveButton(R.string.connect_adb, (dialog, which) -> {
                    CharSequence portString = editText.getText();
                    if (portString != null && TextUtils.isDigitsOnly(portString)) {
                        int port = Integer.parseInt(portString.toString());
                        viewModel.connect(port);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void pairAdb() {
        View view = getLayoutInflater().inflate(R.layout.dialog_input, null);
        TextInputEditText pairingCodeEditText = view.findViewById(R.id.pairing_code);
        TextInputEditText portNumberEditText = view.findViewById(R.id.port_number);
        viewModel.watchPairingPort().observe(this, port -> {
            if (port != -1) {
                portNumberEditText.setText(String.valueOf(port));
            } else {
                portNumberEditText.setText(null);
            }
        });
        viewModel.getPairingPort();
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.pair_adb)
                .setView(view)
                .setPositiveButton(R.string.pair_adb, (dialog, which) -> {
                    CharSequence pairingCode = pairingCodeEditText.getText();
                    CharSequence portNumberString = portNumberEditText.getText();
                    if (pairingCode != null && pairingCode.length() == 6 && portNumberString != null
                            && TextUtils.isDigitsOnly(portNumberString)) {
                        int port = Integer.parseInt(portNumberString.toString());
                        viewModel.pair(port, pairingCode.toString());
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(dialog -> viewModel.watchPairingPort().removeObservers(this))
                .show();
    }

    private void inlineShell() {
        TextInputLayout layout = new TextInputLayout(this);
        layout.setEndIconMode(TextInputLayout.END_ICON_CLEAR_TEXT);
        layout.setHint(R.string.enter_command);
        TextInputEditText commandInput = new TextInputEditText(this);
        commandInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        layout.addView(commandInput);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.inline_shell)
                .setView(layout)
                .setPositiveButton(R.string.run, (dialog, which) -> {
                    CharSequence command = commandInput.getText();
                    if (command != null && command.length() > 0) {
                        viewModel.executeInline(command.toString());
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
