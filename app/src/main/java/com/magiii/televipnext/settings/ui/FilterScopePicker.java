package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.features.filters.MessageFilterConfig;
import com.magiii.televipnext.features.filters.MessageFilterConfig.FilterRule;
import com.magiii.televipnext.features.filters.MessageSnapshotExtractor;
import com.magiii.televipnext.features.filters.MessageSnapshotExtractor.LocalDialogInfo;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.settings.ui.FilterKeywordChips.WrapChipGroup;
import com.magiii.televipnext.virtuals.tgnet.TelegramChannelClient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Unified "Apply to" scope selector used by {@link MessageFilterSheet} across Global Settings,
 * in-chat rule management, and direct message-context filtering. Lets every rule target any combination
 * of chat categories ({@code Channels}, {@code Groups}, {@code Private Chats}) and/or one or more
 * specific chats chosen via an in-sheet searchable Telegram dialog picker.
 */
final class FilterScopePicker {

    private static final int MAX_VISIBLE_PICKER_ROWS = 100;
    private static final int ERROR_COLOR_LIGHT = 0xFFD93025;
    private static final int ERROR_COLOR_DARK = 0xFFFF6B6B;

    private static final int[] CATEGORY_BITS = {
            MessageFilterConfig.SCOPE_CHANNELS,
            MessageFilterConfig.SCOPE_GROUPS,
            MessageFilterConfig.SCOPE_PRIVATE
    };

    final LinearLayout root;

    private final Activity activity;
    private final UiBottomSheet sheet;
    private final UiDesign.Palette p;
    private final Typeface mediumTf;
    private final boolean rtl;
    private final Runnable beforeOpenPicker;
    private final Runnable onChanged;

    private final TextView summaryTv;
    private final TextView[] categoryChips = new TextView[CATEGORY_BITS.length];
    private final WrapChipGroup chatsChipGroup;

    private int chatScopeMask;
    private final LinkedHashMap<Long, String> selectedChats = new LinkedHashMap<>();

    FilterScopePicker(
            Activity activity,
            UiBottomSheet sheet,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            int initialScopeMask,
            Map<Long, String> initialTargetChats,
            Runnable beforeOpenPicker,
            Runnable onChanged) {
        this.activity = activity;
        this.sheet = sheet;
        this.p = p;
        this.mediumTf = mediumTf;
        this.rtl = rtl;
        this.beforeOpenPicker = beforeOpenPicker;
        this.onChanged = onChanged;
        this.chatScopeMask = initialScopeMask & MessageFilterConfig.SCOPE_ALL;
        if (initialTargetChats != null) {
            for (Map.Entry<Long, String> e : initialTargetChats.entrySet()) {
                if (e.getKey() != null && e.getKey() != 0L) {
                    selectedChats.put(e.getKey(), resolveChatDisplayName(e.getKey(), e.getValue()));
                }
            }
        }

        this.root = new LinearLayout(activity);
        this.root.setOrientation(LinearLayout.VERTICAL);

        // Header row: "Apply to" + concise live summary
        LinearLayout headerRow = new LinearLayout(activity);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView titleTv = new TextView(activity);
        titleTv.setText(Translator.get(Keys.FilterScopeTitle));
        titleTv.setTextColor(p.textMuted);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        titleTv.setTypeface(mediumTf);
        titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        this.summaryTv = new TextView(activity);
        this.summaryTv.setTextColor(p.accentBlue);
        this.summaryTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        this.summaryTv.setTypeface(mediumTf);
        this.summaryTv.setSingleLine(true);
        this.summaryTv.setEllipsize(TextUtils.TruncateAt.END);
        this.summaryTv.setMaxWidth(dp(activity, 180));

        headerRow.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        headerRow.addView(summaryTv, wrapWrap());
        this.root.addView(headerRow, matchWrap());

        // Row 1: Chat category toggle chips (Channels / Groups / Private Chats)
        String[] catLabels = {
                Translator.get(Keys.FilterScopeChannels),
                Translator.get(Keys.FilterScopeGroups),
                Translator.get(Keys.FilterScopePrivate)
        };
        WrapChipGroup categoryGroup = new WrapChipGroup(activity, 6f, 6f, rtl);
        for (int i = 0; i < CATEGORY_BITS.length; i++) {
            final int bit = CATEGORY_BITS[i];
            TextView chip = buildToggleChip(activity, p, mediumTf, catLabels[i]);
            chip.setOnClickListener(v -> {
                chatScopeMask ^= bit;
                render();
                if (this.onChanged != null) this.onChanged.run();
            });
            categoryChips[i] = chip;
            categoryGroup.addView(chip);
        }
        LinearLayout.LayoutParams catLp = matchWrap();
        catLp.topMargin = dp(activity, 8);
        this.root.addView(categoryGroup, catLp);

        // Row 2: Specific target chat chips + "+ Add chats…" button
        this.chatsChipGroup = new WrapChipGroup(activity, 6f, 6f, rtl);
        LinearLayout.LayoutParams chatsLp = matchWrap();
        chatsLp.topMargin = dp(activity, 8);
        this.root.addView(this.chatsChipGroup, chatsLp);

        render();
    }

    boolean hasAnyTarget() {
        return (chatScopeMask & MessageFilterConfig.SCOPE_ALL) != 0 || !selectedChats.isEmpty();
    }

    void applyToRule(FilterRule rule) {
        if (rule == null) return;
        rule.includedChats = new ArrayList<>();
        for (Map.Entry<Long, String> e : selectedChats.entrySet()) {
            rule.addIncludedChat(e.getKey(), e.getValue());
        }
        rule.chatScopeMask = chatScopeMask & MessageFilterConfig.SCOPE_ALL;
    }

    private void render() {
        for (int i = 0; i < CATEGORY_BITS.length; i++) {
            styleToggleChip(activity, p, categoryChips[i], (chatScopeMask & CATEGORY_BITS[i]) != 0);
        }

        chatsChipGroup.removeAllViews();
        for (Map.Entry<Long, String> e : selectedChats.entrySet()) {
            final long did = e.getKey();
            final String title = e.getValue();
            chatsChipGroup.addView(buildRemovableChatChip(did, title));
        }
        chatsChipGroup.addView(buildAddChatChip());

        String summary = formatScopeSummary(chatScopeMask, selectedChats);
        if (summary.isEmpty()) {
            summaryTv.setVisibility(View.GONE);
        } else {
            summaryTv.setText(summary);
            summaryTv.setVisibility(View.VISIBLE);
        }
    }

    private View buildRemovableChatChip(long dialogId, String title) {
        LinearLayout chip = new LinearLayout(activity);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(activity, 10), dp(activity, 5), dp(activity, 8), dp(activity, 5));

        int r = Color.red(p.accentBlue);
        int g = Color.green(p.accentBlue);
        int b = Color.blue(p.accentBlue);
        float radius = dp(activity, 16);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(radius);
        bg.setColor(Color.argb(p.light ? 24 : 40, r, g, b));
        bg.setStroke(dp(activity, 1), Color.argb(p.light ? 88 : 115, r, g, b));
        chip.setBackground(bg);
        chip.setForeground(UiDesign.createPillRippleOverlay(p.ripple, radius));
        UiDesign.attachPressScale(chip);

        TextView labelTv = new TextView(activity);
        labelTv.setText(truncate(title, 22));
        labelTv.setTextColor(p.accentBlue);
        labelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        labelTv.setTypeface(mediumTf);
        labelTv.setSingleLine(true);

        TextView removeTv = new TextView(activity);
        removeTv.setText("\u00D7");
        removeTv.setTextColor(Color.argb(p.light ? 190 : 210, r, g, b));
        removeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        removeTv.setTypeface(mediumTf);
        LinearLayout.LayoutParams xLp = wrapWrap();
        xLp.setMarginStart(dp(activity, 5));

        chip.addView(labelTv, wrapWrap());
        chip.addView(removeTv, xLp);
        chip.setOnClickListener(v -> {
            selectedChats.remove(dialogId);
            render();
            if (onChanged != null) onChanged.run();
        });
        return chip;
    }

    private View buildAddChatChip() {
        TextView btn = new TextView(activity);
        btn.setText("+ " + Translator.get(Keys.FilterAddChats));
        btn.setTextColor(p.accentBlue);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btn.setTypeface(mediumTf);
        btn.setSingleLine(true);
        btn.setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), dp(activity, 6));

        int r = Color.red(p.accentBlue);
        int g = Color.green(p.accentBlue);
        int b = Color.blue(p.accentBlue);
        float radius = dp(activity, 16);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(radius);
        bg.setColor(Color.argb(p.light ? 10 : 20, r, g, b));
        bg.setStroke(dp(activity, 1), Color.argb(p.light ? 105 : 130, r, g, b));
        btn.setBackground(bg);
        btn.setForeground(UiDesign.createPillRippleOverlay(p.ripple, radius));
        UiDesign.attachPressScale(btn);
        btn.setOnClickListener(v -> openChatPickerPage());
        return btn;
    }

    // -------------------------------------------------------------------------
    // In-Sheet Searchable Chat Picker Sub-Page
    // -------------------------------------------------------------------------

    private void openChatPickerPage() {
        if (beforeOpenPicker != null) beforeOpenPicker.run();
        final EditText[] searchEtHolder = new EditText[1];
        final TelegramChannelClient.Handle[] activeResolve = new TelegramChannelClient.Handle[1];
        final boolean[] pageClosed = {false};

        Runnable cleanupPicker = () -> {
            pageClosed[0] = true;
            hideKeyboard(activity, searchEtHolder[0]);
            if (activeResolve[0] != null) {
                activeResolve[0].cancel();
                activeResolve[0] = null;
            }
        };

        LinearLayout page = sheet.pushPage(
                Translator.get(Keys.FilterPickChatsTitle),
                () -> {
                    cleanupPicker.run();
                    render();
                    if (onChanged != null) onChanged.run();
                });
        if (page == null) return;
        page.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                cleanupPicker.run();
            }
        });

        // Collect all locally cached dialogs + ensure any already-selected chats appear at top
        List<LocalDialogInfo> loaded = MessageSnapshotExtractor.listLocalDialogs();
        LinkedHashMap<Long, LocalDialogInfo> catalogMap = new LinkedHashMap<>();
        for (LocalDialogInfo d : loaded) {
            if (d != null && d.dialogId != 0L) {
                catalogMap.put(d.dialogId, d);
            }
        }
        List<LocalDialogInfo> allDialogs = new ArrayList<>();
        for (Map.Entry<Long, String> sel : selectedChats.entrySet()) {
            long did = sel.getKey();
            LocalDialogInfo existing = catalogMap.remove(did);
            if (existing != null) {
                allDialogs.add(existing);
            } else {
                allDialogs.add(new LocalDialogInfo(
                        did,
                        resolveChatDisplayName(did, sel.getValue()),
                        MessageSnapshotExtractor.resolveLocalPeerUsername(did),
                        inferScopeBit(did)));
            }
        }
        allDialogs.addAll(catalogMap.values());

        // 1. Search Box + Category Filter Pills Card
        LinearLayout searchCard = createCard(activity, p);
        searchCard.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));

        EditText searchEt = new EditText(activity);
        searchEtHolder[0] = searchEt;
        searchEt.setHint(Translator.get(Keys.FilterPickChatsSearch));
        searchEt.setTextColor(p.textPrimary);
        searchEt.setHintTextColor(p.textMuted);
        searchEt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        searchEt.setBackground(null);
        searchEt.setSingleLine(true);
        searchEt.setGravity(Gravity.CENTER_VERTICAL | (rtl ? Gravity.RIGHT : Gravity.LEFT));
        searchEt.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        searchEt.setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 6), dp(activity, 8));

        LinearLayout searchPill = new LinearLayout(activity);
        searchPill.setOrientation(LinearLayout.HORIZONTAL);
        searchPill.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        searchPill.setGravity(Gravity.CENTER_VERTICAL);
        searchPill.setBackground(UiDesign.createPillDrawable(p, dp(activity, 12f)));

        TextView clearBtn = new TextView(activity);
        clearBtn.setText("\u00D7");
        clearBtn.setTextColor(p.textMuted);
        clearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        clearBtn.setGravity(Gravity.CENTER);
        clearBtn.setVisibility(View.GONE);
        clearBtn.setOnClickListener(v -> searchEt.setText(""));

        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(dp(activity, 34), dp(activity, 34));
        if (rtl) {
            searchPill.addView(clearBtn, clrLp);
            searchPill.addView(searchEt, etLp);
        } else {
            searchPill.addView(searchEt, etLp);
            searchPill.addView(clearBtn, clrLp);
        }
        searchCard.addView(searchPill, matchWrap());

        // Filter pills: All Chats | Channels | Groups | Private Chats
        final int[] filterValues = {
                0,
                MessageFilterConfig.SCOPE_CHANNELS,
                MessageFilterConfig.SCOPE_GROUPS,
                MessageFilterConfig.SCOPE_PRIVATE
        };
        final String[] filterLabels = {
                Translator.get(Keys.FilterScopeAllChats),
                Translator.get(Keys.FilterScopeChannels),
                Translator.get(Keys.FilterScopeGroups),
                Translator.get(Keys.FilterScopePrivate)
        };
        final int[] activeFilter = {0};
        WrapChipGroup filterGroup = new WrapChipGroup(activity, 6f, 6f, rtl);
        final TextView[] filterChips = new TextView[filterValues.length];
        for (int i = 0; i < filterValues.length; i++) {
            filterChips[i] = buildToggleChip(activity, p, mediumTf, filterLabels[i]);
            filterGroup.addView(filterChips[i]);
        }
        LinearLayout.LayoutParams fgLp = matchWrap();
        fgLp.topMargin = dp(activity, 9);
        searchCard.addView(filterGroup, fgLp);
        page.addView(searchCard, matchWrap());

        // 2. Direct @username / ID quick-add card (visible when typing an @username or ID)
        LinearLayout directCard = createCard(activity, p);
        directCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams dcLp = matchWrap();
        dcLp.topMargin = dp(activity, 10);
        page.addView(directCard, dcLp);

        // 3. Dialogs List Card
        LinearLayout listCard = createCard(activity, p);
        LinearLayout.LayoutParams lcLp = matchWrap();
        lcLp.topMargin = dp(activity, 10);
        page.addView(listCard, lcLp);

        // 4. Primary Done button
        float btnRadius = dp(activity, p.usesFloatingChrome ? 13f : 10f);
        TextView doneBtn = new TextView(activity);
        doneBtn.setTextColor(Color.WHITE);
        doneBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        doneBtn.setTypeface(mediumTf);
        doneBtn.setGravity(Gravity.CENTER);
        doneBtn.setBackground(UiDesign.createPrimaryButtonDrawable(p, btnRadius));
        doneBtn.setForeground(UiDesign.createPillRippleOverlay(Color.argb(46, 255, 255, 255), btnRadius));
        UiDesign.attachPressScale(doneBtn);
        doneBtn.setOnClickListener(v -> sheet.popPage());
        LinearLayout.LayoutParams doneLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 44));
        doneLp.topMargin = dp(activity, 12);
        page.addView(doneBtn, doneLp);

        int errorColor = p.light ? ERROR_COLOR_LIGHT : ERROR_COLOR_DARK;

        Runnable syncDoneLabel = () -> {
            String base = Translator.get(Keys.Done);
            int cnt = selectedChats.size();
            doneBtn.setText(cnt > 0 ? (base + " (" + cnt + ")") : base);
        };

        final Runnable[] renderListHolder = new Runnable[1];
        renderListHolder[0] = () -> {
            syncDoneLabel.run();
            for (int i = 0; i < filterValues.length; i++) {
                styleToggleChip(activity, p, filterChips[i], activeFilter[0] == filterValues[i]);
            }

            String rawQuery = searchEt.getText() != null ? searchEt.getText().toString().trim() : "";
            String lowerQuery = rawQuery.toLowerCase(Locale.US);
            clearBtn.setVisibility(rawQuery.isEmpty() ? View.GONE : View.VISIBLE);

            // Populate direct @username / numeric ID lookup card if query matches
            directCard.removeAllViews();
            directCard.setVisibility(View.GONE);
            if (!rawQuery.isEmpty()) {
                Long parsedNumericId = parseManualDialogId(rawQuery);
                String normUn = parsedNumericId == null ? TelegramChannelClient.normalizeUsername(rawQuery) : null;
                boolean alreadyExactInList = false;
                for (LocalDialogInfo d : allDialogs) {
                    if (parsedNumericId != null && d.dialogId == parsedNumericId) {
                        alreadyExactInList = true;
                        break;
                    }
                    if (normUn != null && d.username != null && d.username.equalsIgnoreCase(normUn)) {
                        alreadyExactInList = true;
                        break;
                    }
                }
                if (!alreadyExactInList && (parsedNumericId != null || (normUn != null && (rawQuery.startsWith("@") || rawQuery.contains("t.me/"))))) {
                    String displayTarget = parsedNumericId != null ? ("ID " + parsedNumericId) : ("@" + normUn);
                    LinearLayout row = new LinearLayout(activity);
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setPadding(dp(activity, 14), dp(activity, 11), dp(activity, 14), dp(activity, 11));
                    row.setBackground(UiDesign.createRowRipple(p.ripple));

                    TextView addTv = new TextView(activity);
                    addTv.setText("+ " + String.format(Locale.getDefault(),
                            Translator.get(Keys.FilterPickChatsAddDirect), displayTarget));
                    addTv.setTextColor(p.accentBlue);
                    addTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                    addTv.setTypeface(mediumTf);
                    addTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                    addTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                    row.addView(addTv, matchWrap());

                    TextView statusTv = new TextView(activity);
                    statusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                    statusTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                    statusTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                    statusTv.setVisibility(View.GONE);
                    LinearLayout.LayoutParams stLp = matchWrap();
                    stLp.topMargin = dp(activity, 4);
                    row.addView(statusTv, stLp);

                    row.setOnClickListener(v -> {
                        hideKeyboard(activity, searchEt);
                        if (parsedNumericId != null) {
                            String resolvedTitle = resolveChatDisplayName(parsedNumericId, null);
                            LocalDialogInfo info = new LocalDialogInfo(
                                    parsedNumericId,
                                    resolvedTitle,
                                    MessageSnapshotExtractor.resolveLocalPeerUsername(parsedNumericId),
                                    inferScopeBit(parsedNumericId));
                            selectedChats.put(info.dialogId, info.title);
                            allDialogs.removeIf(d -> d.dialogId == info.dialogId);
                            allDialogs.add(0, info);
                            searchEt.setText("");
                            render();
                            if (onChanged != null) onChanged.run();
                            renderListHolder[0].run();
                            return;
                        }
                        LocalDialogInfo local = MessageSnapshotExtractor.resolveLocalDialogByUsername(normUn);
                        if (local != null && local.dialogId != 0L) {
                            selectedChats.put(local.dialogId, local.title);
                            allDialogs.removeIf(d -> d.dialogId == local.dialogId);
                            allDialogs.add(0, local);
                            searchEt.setText("");
                            render();
                            if (onChanged != null) onChanged.run();
                            renderListHolder[0].run();
                            return;
                        }
                        statusTv.setTextColor(p.accentBlue);
                        statusTv.setText(Translator.get(Keys.FilterShadowBanResolving));
                        statusTv.setVisibility(View.VISIBLE);
                        row.setEnabled(false);
                        if (activeResolve[0] != null) activeResolve[0].cancel();
                        activeResolve[0] = TelegramChannelClient.resolveChannel(normUn, false, ch -> {
                            activeResolve[0] = null;
                            if (pageClosed[0] || !sheet.dialog.isShowing()) return;
                            row.setEnabled(true);
                            if (ch != null && ch.channelId > 0L) {
                                long did = -ch.channelId;
                                String ttl = resolveChatDisplayName(did, "@" + ch.username);
                                LocalDialogInfo info = new LocalDialogInfo(
                                        did, ttl, ch.username, inferScopeBit(did));
                                selectedChats.put(info.dialogId, info.title);
                                allDialogs.removeIf(d -> d.dialogId == info.dialogId);
                                allDialogs.add(0, info);
                                searchEt.setText("");
                                render();
                                if (onChanged != null) onChanged.run();
                                renderListHolder[0].run();
                            } else {
                                statusTv.setTextColor(errorColor);
                                statusTv.setText(Translator.get(Keys.FilterShadowBanNotFound));
                                statusTv.setVisibility(View.VISIBLE);
                            }
                        });
                    });

                    directCard.addView(row, matchWrap());
                    directCard.setVisibility(View.VISIBLE);
                }
            }

            // Filter & render dialogs list
            listCard.removeAllViews();
            int shown = 0;
            for (LocalDialogInfo d : allDialogs) {
                if (activeFilter[0] != 0 && d.scopeBit != activeFilter[0]) {
                    continue;
                }
                if (!lowerQuery.isEmpty()) {
                    boolean matchTitle = d.title != null && d.title.toLowerCase(Locale.US).contains(lowerQuery);
                    boolean matchUn = d.username != null && ("@" + d.username).toLowerCase(Locale.US).contains(lowerQuery);
                    boolean matchId = String.valueOf(d.dialogId).contains(lowerQuery);
                    if (!matchTitle && !matchUn && !matchId) continue;
                }
                if (shown > 0) {
                    listCard.addView(CreditsSheet.createDivider(activity, p));
                }
                listCard.addView(buildDialogPickerRow(d, syncDoneLabel));
                shown++;
                if (shown >= MAX_VISIBLE_PICKER_ROWS) break;
            }

            if (shown == 0) {
                TextView emptyTv = new TextView(activity);
                emptyTv.setText(Translator.get(Keys.FilterPickChatsEmpty));
                emptyTv.setTextColor(p.textSecondary);
                emptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                emptyTv.setGravity(Gravity.CENTER);
                emptyTv.setPadding(dp(activity, 16), dp(activity, 20), dp(activity, 16), dp(activity, 20));
                listCard.addView(emptyTv, matchWrap());
            }
        };

        for (int i = 0; i < filterValues.length; i++) {
            final int fv = filterValues[i];
            filterChips[i].setOnClickListener(v -> {
                activeFilter[0] = fv;
                renderListHolder[0].run();
            });
        }

        searchEt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { renderListHolder[0].run(); }
        });

        renderListHolder[0].run();
    }

    private View buildDialogPickerRow(LocalDialogInfo info, Runnable onToggle) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(activity, 54));
        row.setPadding(dp(activity, 14), dp(activity, 9), dp(activity, 14), dp(activity, 9));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(activity);
        titleTv.setText(info.title);
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        titleTv.setTypeface(mediumTf);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        String typeLabel = scopeBitLabel(info.scopeBit);
        String subText = !TextUtils.isEmpty(info.username)
                ? (typeLabel + " \u00B7 @" + info.username)
                : typeLabel;
        TextView subTv = new TextView(activity);
        subTv.setText(subText);
        subTv.setTextColor(p.textSecondary);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        subTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams subLp = matchWrap();
        subLp.topMargin = dp(activity, 2);

        textCol.addView(titleTv, matchWrap());
        textCol.addView(subTv, subLp);

        TextView checkView = new TextView(activity);
        checkView.setGravity(Gravity.CENTER);
        checkView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        checkView.setTypeface(mediumTf);

        Runnable syncCheck = () -> {
            boolean checked = selectedChats.containsKey(info.dialogId);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            if (checked) {
                circle.setColor(p.accentBlue);
                checkView.setText("\u2713");
                checkView.setTextColor(Color.WHITE);
            } else {
                circle.setColor(Color.TRANSPARENT);
                circle.setStroke(dp(activity, 1.5f), p.textMuted);
                checkView.setText("");
            }
            checkView.setBackground(circle);
        };
        syncCheck.run();

        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams ckLp = new LinearLayout.LayoutParams(dp(activity, 24), dp(activity, 24));
        if (rtl) {
            ckLp.rightMargin = dp(activity, 12);
            row.addView(checkView, ckLp);
            row.addView(textCol, tcLp);
        } else {
            tcLp.rightMargin = dp(activity, 12);
            row.addView(textCol, tcLp);
            row.addView(checkView, ckLp);
        }

        row.setOnClickListener(v -> {
            if (selectedChats.containsKey(info.dialogId)) {
                selectedChats.remove(info.dialogId);
            } else {
                selectedChats.put(info.dialogId, info.title);
            }
            syncCheck.run();
            render();
            if (onToggle != null) onToggle.run();
            if (onChanged != null) onChanged.run();
        });
        return row;
    }

    // -------------------------------------------------------------------------
    // Shared Scope Summary Formatting (used by FilterScopePicker & Rule List)
    // -------------------------------------------------------------------------

    static String formatScopeSummary(FilterRule rule) {
        if (rule == null) return "";
        int mask = rule.getEffectiveChatScopeMask();
        LinkedHashMap<Long, String> chats = new LinkedHashMap<>();
        for (MessageFilterConfig.ChatRef c : rule.getIncludedChats()) {
            chats.put(c.id, resolveChatDisplayName(c.id, c.title));
        }
        return formatScopeSummary(mask, chats);
    }

    static String formatScopeSummary(int mask, Map<Long, String> targetChats) {
        int m = mask & MessageFilterConfig.SCOPE_ALL;
        String catSummary = "";
        if (m == MessageFilterConfig.SCOPE_ALL) {
            catSummary = Translator.get(Keys.FilterScopeAllChats);
        } else if (m != 0) {
            List<String> parts = new ArrayList<>();
            if ((m & MessageFilterConfig.SCOPE_CHANNELS) != 0) parts.add(Translator.get(Keys.FilterScopeChannels));
            if ((m & MessageFilterConfig.SCOPE_GROUPS) != 0) parts.add(Translator.get(Keys.FilterScopeGroups));
            if ((m & MessageFilterConfig.SCOPE_PRIVATE) != 0) parts.add(Translator.get(Keys.FilterScopePrivate));
            catSummary = TextUtils.join(", ", parts);
        }

        int chatCount = targetChats != null ? targetChats.size() : 0;
        if (chatCount == 0) {
            return catSummary;
        }
        if (!catSummary.isEmpty()) {
            if (chatCount == 1) {
                String first = targetChats.values().iterator().next();
                return catSummary + " + " + truncate(first, 18);
            }
            return catSummary + " +" + chatCount;
        }
        List<String> names = new ArrayList<>();
        for (String name : targetChats.values()) {
            names.add(truncate(name, 20));
            if (names.size() >= 2) break;
        }
        String joined = TextUtils.join(", ", names);
        if (chatCount > 2) {
            return joined + " (+" + (chatCount - 2) + ")";
        }
        return joined;
    }

    static String resolveChatDisplayName(long dialogId, String fallbackTitle) {
        if (fallbackTitle != null && !fallbackTitle.trim().isEmpty()) {
            return fallbackTitle.trim();
        }
        String live = MessageSnapshotExtractor.resolveLocalPeerTitle(dialogId);
        if (live != null && !live.trim().isEmpty()) {
            return live.trim();
        }
        return "Chat " + dialogId;
    }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    private static Long parseManualDialogId(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.startsWith("#")) s = s.substring(1).trim();
        if (s.isEmpty()) return null;
        try {
            long val = Long.parseLong(s);
            if (val == 0L) return null;
            // Convert Bot-API style -100xxxxxxxxxx to Telegram Android signed -xxxxxxxxxx
            if (val <= -1_000_000_000_000L) {
                val = val + 1_000_000_000_000L;
            }
            return val;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static int inferScopeBit(long dialogId) {
        if (dialogId > 0L) return MessageFilterConfig.SCOPE_PRIVATE;
        return MessageSnapshotExtractor.isLocalBroadcastChannel(dialogId)
                ? MessageFilterConfig.SCOPE_CHANNELS
                : MessageFilterConfig.SCOPE_GROUPS;
    }

    private static String scopeBitLabel(int scopeBit) {
        if (scopeBit == MessageFilterConfig.SCOPE_CHANNELS) return Translator.get(Keys.FilterScopeChannels);
        if (scopeBit == MessageFilterConfig.SCOPE_PRIVATE) return Translator.get(Keys.FilterScopePrivate);
        return Translator.get(Keys.FilterScopeGroups);
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() > maxLen ? t.substring(0, maxLen - 1) + "\u2026" : t;
    }

    private static TextView buildToggleChip(Context ctx, UiDesign.Palette p, Typeface tf, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(tf);
        tv.setSingleLine(true);
        tv.setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6));
        tv.setBackground(new GradientDrawable());
        tv.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(ctx, 13)));
        tv.setClipToOutline(true);
        UiDesign.attachPressScale(tv);
        return tv;
    }

    private static void styleToggleChip(Context ctx, UiDesign.Palette p, TextView chip, boolean active) {
        GradientDrawable bg = (GradientDrawable) chip.getBackground();
        bg.setCornerRadius(dp(ctx, 13));
        bg.setColor(active ? p.accentSoft : p.divider);
        bg.setStroke(
                active ? Math.max(1, dp(ctx, 0.8f)) : 0,
                active ? Color.argb(95, Color.red(p.accentBlue), Color.green(p.accentBlue), Color.blue(p.accentBlue)) : Color.TRANSPARENT);
        chip.setTextColor(active ? p.accentBlue : p.textSecondary);
    }

    private static LinearLayout createCard(Context ctx, UiDesign.Palette p) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiDesign.createCardDrawable(p, dp(ctx, p.cardRadiusDp)));
        card.setClipToOutline(true);
        return card;
    }

    private static void hideKeyboard(Activity activity, View view) {
        if (activity == null || view == null) return;
        try {
            InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        } catch (Throwable ignored) {}
    }

    private static int dp(Context ctx, float dp) {
        return CreditsSheet.dp(ctx, dp);
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams wrapWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
