// SPDX-License-Identifier: GPL-3.0-or-later OR Apache-2.0

package io.github.muntashirakon.adb.testapp;

import android.os.Bundle;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.View;
import android.widget.ScrollView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.textfield.TextInputEditText;

public class ShellActivity extends AppCompatActivity {
    private ScrollView scrollView;
    private AppCompatTextView commandOutput;
    private TextInputEditText commandInput;
    private MainViewModel viewModel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_shell);
        setSupportActionBar(findViewById(R.id.toolbar));
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        scrollView = findViewById(R.id.scrollView);
        commandOutput = findViewById(R.id.command_output);
        commandInput = findViewById(R.id.command_input);
        viewModel = new ViewModelProvider((App) getApplication(),
                ViewModelProvider.AndroidViewModelFactory.getInstance(getApplication()))
                .get(MainViewModel.class);
        commandInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                CharSequence command = commandInput.getText();
                if (command != null && command.length() > 0) {
                    viewModel.execute(command.toString());
                    commandInput.setText(null);
                }
                return true;
            }
            return false;
        });
        viewModel.watchCommandOutput().observe(this, output -> {
            boolean followOutput = isCommandOutputAtBottom();
            commandOutput.setText(output == null ? "" : output);
            if (followOutput) {
                scrollView.post(() -> {
                    View content = scrollView.getChildAt(0);
                    if (content != null) {
                        scrollView.scrollTo(0, content.getBottom());
                    }
                });
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        commandInput.requestFocus();
        commandInput.post(() -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            imm.showSoftInput(commandInput, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(commandInput.getWindowToken(), 0);
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    private boolean isCommandOutputAtBottom() {
        View content = scrollView.getChildAt(0);
        if (content == null) {
            return true;
        }
        int distanceFromBottom = content.getBottom() - (scrollView.getScrollY() + scrollView.getHeight());
        return distanceFromBottom <= getResources().getDisplayMetrics().density * 24;
    }
}
