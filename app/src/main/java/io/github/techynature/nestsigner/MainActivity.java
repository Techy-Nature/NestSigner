package io.github.techynature.nestsigner;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.text.DateFormat;
import java.util.Arrays;

import io.github.techynature.nestsigner.core.CertInfo;
import io.github.techynature.nestsigner.core.KeystoreFactory;

public class MainActivity extends Activity {

    private static final int REQ_SAVE_KEYSTORE = 42;
    private static final int MIN_PASSWORD = 6;
    private static final String STATE_MODE = "mode";
    private static final int MODE_CREATE = 0;
    private static final int MODE_SIGN = 1;
    private static final int MODE_EXTRACT = 2;

    private ScrollView root;
    private TextView tabCreate, tabSign, tabExtract;
    private View createSection, signSection, extractSection;
    private SignScreen signScreen;
    private ExtractScreen extractScreen;

    private EditText fileName, storePw, storePw2, alias, keyPw, keyPw2;
    private EditText cn, ou, org, city, state, country, years;
    private CheckBox samePw;
    private View keyPwGroup, resultCard;
    private TextView errorText, resultText;
    private Button createButton;

    private final Handler main = new Handler(Looper.getMainLooper());
    private String lastDetails = "";
    private int mode;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        Ui.BuildConfigInfo.init(this);

        root = findViewById(R.id.root);
        tabCreate = findViewById(R.id.tab_create);
        tabSign = findViewById(R.id.tab_sign);
        tabExtract = findViewById(R.id.tab_extract);
        createSection = findViewById(R.id.create_section);
        signSection = findViewById(R.id.sign_section);
        extractSection = findViewById(R.id.extract_section);

        fileName = findViewById(R.id.file_name);
        storePw = findViewById(R.id.store_pw);
        storePw2 = findViewById(R.id.store_pw2);
        alias = findViewById(R.id.alias);
        samePw = findViewById(R.id.same_pw);
        keyPwGroup = findViewById(R.id.key_pw_group);
        keyPw = findViewById(R.id.key_pw);
        keyPw2 = findViewById(R.id.key_pw2);
        cn = findViewById(R.id.cn);
        ou = findViewById(R.id.ou);
        org = findViewById(R.id.org);
        city = findViewById(R.id.city);
        state = findViewById(R.id.state);
        country = findViewById(R.id.country);
        years = findViewById(R.id.years);
        errorText = findViewById(R.id.error_text);
        createButton = findViewById(R.id.create_button);
        resultCard = findViewById(R.id.result_card);
        resultText = findViewById(R.id.result_text);

        signScreen = new SignScreen(this, root);
        extractScreen = new ExtractScreen(this, root, new ExtractScreen.Listener() {
            @Override
            public void signApk(Uri uri, String name) {
                signScreen.useApk(uri, name);
                setMode(MODE_SIGN);
            }

            @Override
            public void signFolder(Uri treeUri, String docId, String name) {
                signScreen.useFolder(treeUri, docId, name);
                setMode(MODE_SIGN);
            }
        });

        applyInsets();

        tabCreate.setOnClickListener(v -> setMode(MODE_CREATE));
        tabSign.setOnClickListener(v -> setMode(MODE_SIGN));
        tabExtract.setOnClickListener(v -> setMode(MODE_EXTRACT));
        setMode(savedInstanceState != null ? savedInstanceState.getInt(STATE_MODE, MODE_CREATE) : MODE_CREATE);

        samePw.setOnCheckedChangeListener((b, checked) ->
                keyPwGroup.setVisibility(checked ? View.GONE : View.VISIBLE));
        keyPwGroup.setVisibility(samePw.isChecked() ? View.GONE : View.VISIBLE);

        ((CheckBox) findViewById(R.id.show_pw)).setOnCheckedChangeListener((b, checked) ->
                Ui.setPasswordsVisible(checked, storePw, storePw2, keyPw, keyPw2));
        ((CheckBox) findViewById(R.id.sign_show_pw)).setOnCheckedChangeListener((b, checked) ->
                Ui.setPasswordsVisible(checked, signScreen.passwordFields()));

        createButton.setOnClickListener(v -> onCreateClicked());
        findViewById(R.id.copy_button).setOnClickListener(v -> copyDetails());
        findViewById(R.id.again_button).setOnClickListener(v -> {
            resultCard.setVisibility(View.GONE);
            createButton.setVisibility(View.VISIBLE);
            root.smoothScrollTo(0, 0);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The user may be coming back from the All files access setting
        signScreen.refreshAccessOffer();
        extractScreen.refreshAccessOffer();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_MODE, mode);
    }

    private void setMode(int m) {
        mode = m;
        createSection.setVisibility(m == MODE_CREATE ? View.VISIBLE : View.GONE);
        signSection.setVisibility(m == MODE_SIGN ? View.VISIBLE : View.GONE);
        extractSection.setVisibility(m == MODE_EXTRACT ? View.VISIBLE : View.GONE);
        styleTab(tabCreate, m == MODE_CREATE);
        styleTab(tabSign, m == MODE_SIGN);
        styleTab(tabExtract, m == MODE_EXTRACT);
        root.scrollTo(0, 0);
    }

    private void styleTab(TextView tab, boolean selected) {
        tab.setSelected(selected);
        tab.setBackgroundResource(selected ? R.drawable.tab_selected : 0);
        tab.setTextColor(getColor(selected ? R.color.on_accent : R.color.text2));
    }

    /** Keeps content clear of the status bar, nav bar and keyboard (Android 15 draws edge-to-edge). */
    private void applyInsets() {
        final int base = root.getPaddingTop();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottom, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
                top = bars.top; bottom = bars.bottom; left = bars.left; right = bars.right;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            v.setPadding(left, base + top, right, base + bottom);
            return insets;
        });
    }

    // ---------- create: validation ----------

    private String validate() {
        String name = cleanFileName();
        if (name.isEmpty()) return "Enter a file name for the keystore.";

        String pwError = checkPasswords(storePw, storePw2, "Keystore password");
        if (pwError != null) return pwError;

        String aliasError = KeystoreFactory.validateAlias(alias.getText().toString());
        if (aliasError != null) return aliasError;

        if (!samePw.isChecked()) {
            pwError = checkPasswords(keyPw, keyPw2, "Key password");
            if (pwError != null) return pwError;
        }

        String certError = certInfo().validate();
        if (certError != null) return certError;

        int y = validityYears();
        if (y < 1 || y > 100) return "Validity must be between 1 and 100 years.";
        return null;
    }

    private static String checkPasswords(EditText a, EditText b, String label) {
        String p1 = a.getText().toString();
        String p2 = b.getText().toString();
        if (p1.length() < MIN_PASSWORD) return label + " must be at least " + MIN_PASSWORD + " characters.";
        if (!p1.equals(p2)) return label + "s don't match.";
        return null;
    }

    private String cleanFileName() {
        String n = fileName.getText().toString().trim();
        if (n.toLowerCase().endsWith(".jks")) n = n.substring(0, n.length() - 4);
        return n.replaceAll("[\\\\/:*?\"<>|\\s]+", "-");
    }

    private CertInfo certInfo() {
        return new CertInfo(text(cn), text(ou), text(org), text(city), text(state), text(country));
    }

    private int validityYears() {
        try {
            return Integer.parseInt(text(years));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String text(EditText e) {
        return e.getText().toString().trim();
    }

    private void showError(String msg) {
        errorText.setText(msg);
        errorText.setVisibility(msg == null ? View.GONE : View.VISIBLE);
        if (msg != null) Ui.scrollTo(root, errorText);
    }

    // ---------- create: generate + save ----------

    private void onCreateClicked() {
        String err = validate();
        showError(err);
        if (err != null) return;

        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, cleanFileName() + ".jks");
        try {
            startActivityForResult(i, REQ_SAVE_KEYSTORE);
        } catch (Exception e) {
            showError("This device has no file picker to save with.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (signScreen.handleResult(requestCode, resultCode, data)) return;
        if (extractScreen.handleResult(requestCode, resultCode, data)) return;
        if (requestCode != REQ_SAVE_KEYSTORE) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            Toast.makeText(this, "Save cancelled", Toast.LENGTH_SHORT).show();
            return;
        }
        // Re-check in case the screen was rebuilt while the picker was open
        String err = validate();
        if (err != null) {
            showError(err);
            return;
        }
        generateAndSave(data.getData());
    }

    private void generateAndSave(Uri target) {
        final String aliasText = alias.getText().toString();
        final char[] store = storePw.getText().toString().toCharArray();
        final char[] key = samePw.isChecked() ? store.clone() : keyPw.getText().toString().toCharArray();
        final CertInfo info = certInfo();
        final int y = validityYears();
        final String shownName = cleanFileName() + ".jks";

        setBusy(true);
        new Thread(() -> {
            String error = null;
            Throwable problem = null;
            KeystoreFactory.Result result = null;
            File temp = new File(getCacheDir(), "new-keystore.jks");
            String step = "creating the key";
            try {
                result = KeystoreFactory.create(aliasText, store, key, info, y);
                step = "saving the keystore";
                try (FileOutputStream f = new FileOutputStream(temp)) {
                    f.write(result.jksBytes);
                }
                Ui.writeToDocument(this, temp, target);
            } catch (Throwable t) {
                // Catch everything so a failure is never silent
                error = "Something went wrong while " + step + ".";
                problem = t;
                try {
                    DocumentsContract.deleteDocument(getContentResolver(), target);
                } catch (Throwable ignored) {
                    // leave it; the picker's provider may not support deleting
                }
            } finally {
                Arrays.fill(store, '\0');
                Arrays.fill(key, '\0');
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
            final String finalError = error;
            final Throwable finalProblem = problem;
            final KeystoreFactory.Result finalResult = result;
            main.post(() -> {
                setBusy(false);
                if (finalError != null) {
                    showError(finalError);
                    Ui.showProblem(this, "Couldn't save the keystore", finalError, finalProblem);
                } else {
                    showResult(finalResult, shownName);
                }
            });
        }, "nestsigner-generate").start();
    }

    private void setBusy(boolean busy) {
        createButton.setEnabled(!busy);
        createButton.setText(busy ? R.string.creating : R.string.create);
    }

    private void showResult(KeystoreFactory.Result r, String shownName) {
        String until = DateFormat.getDateInstance(DateFormat.LONG).format(r.notAfter);
        lastDetails = "File: " + shownName
                + "\nAlias: " + r.alias
                + "\nKey: RSA " + KeystoreFactory.KEY_SIZE + "-bit"
                + "\nCertificate: " + r.subject
                + "\nValid until: " + until
                + "\n\nSHA-1:\n" + r.sha1
                + "\n\nSHA-256:\n" + r.sha256;
        resultText.setText(lastDetails);

        // Passwords are no longer needed on screen
        for (EditText e : new EditText[] {storePw, storePw2, keyPw, keyPw2}) e.setText("");

        createButton.setVisibility(View.GONE);
        resultCard.setVisibility(View.VISIBLE);
        Ui.scrollTo(root, resultCard);
    }

    private void copyDetails() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Keystore details", lastDetails));
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
        }
    }
}
