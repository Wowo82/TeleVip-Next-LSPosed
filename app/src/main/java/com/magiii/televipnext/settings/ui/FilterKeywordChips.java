package com.magiii.televipnext.settings.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.features.filters.MessageFilterConfig;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reusable mobile-first dual-color keyword tag editor (red Blocked chips stacked directly above
 * green Whitelist exception chips, tap {@code +} to add blocked keyword, long-press {@code +} to
 * add whitelist keyword) used inside {@link MessageFilterSheet}'s unified rule composer.
 */
final class FilterKeywordChips {

    static final int BLOCK_FG_LIGHT = 0xFFD93025;
    static final int BLOCK_FG_DARK = 0xFFFF6B6B;
    static final int BLOCK_BG_LIGHT = 0x1AD93025;
    static final int BLOCK_BG_DARK = 0x26FF6B6B;
    static final int BLOCK_STROKE_LIGHT = 0x55D93025;
    static final int BLOCK_STROKE_DARK = 0x66FF6B6B;

    static final int WHITE_FG_LIGHT = 0xFF188038;
    static final int WHITE_FG_DARK = 0xFF4ADE80;
    static final int WHITE_BG_LIGHT = 0x1A188038;
    static final int WHITE_BG_DARK = 0x244ADE80;
    static final int WHITE_STROKE_LIGHT = 0x55188038;
    static final int WHITE_STROKE_DARK = 0x664ADE80;

    private FilterKeywordChips() {}

    /**
     * Simple multi-row wrapping layout for keyword tags and option pills, supporting LTR & RTL.
     */
    static final class WrapChipGroup extends ViewGroup {
        private final int hGap;
        private final int vGap;
        private final boolean rtl;

        WrapChipGroup(Context ctx, float hGapDp, float vGapDp, boolean rtl) {
            super(ctx);
            this.hGap = CreditsSheet.dp(ctx, hGapDp);
            this.vGap = CreditsSheet.dp(ctx, vGapDp);
            this.rtl = rtl;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int maxW = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                    ? Integer.MAX_VALUE
                    : MeasureSpec.getSize(widthMeasureSpec);
            int availW = Math.max(0, maxW - getPaddingLeft() - getPaddingRight());

            int rowW = 0;
            int rowH = 0;
            int totalH = getPaddingTop() + getPaddingBottom();
            int usedMaxW = 0;
            int childWSpec = availW == Integer.MAX_VALUE
                    ? MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                    : MeasureSpec.makeMeasureSpec(availW, MeasureSpec.AT_MOST);
            int childHSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);

            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                child.measure(childWSpec, childHSpec);
                int cw = child.getMeasuredWidth();
                int ch = child.getMeasuredHeight();
                if (rowW > 0 && rowW + hGap + cw > availW) {
                    totalH += rowH + vGap;
                    usedMaxW = Math.max(usedMaxW, rowW);
                    rowW = cw;
                    rowH = ch;
                } else {
                    if (rowW > 0) rowW += hGap;
                    rowW += cw;
                    rowH = Math.max(rowH, ch);
                }
            }
            if (rowH > 0) {
                totalH += rowH;
                usedMaxW = Math.max(usedMaxW, rowW);
            }
            int finalW = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY
                    ? maxW
                    : Math.min(maxW, usedMaxW + getPaddingLeft() + getPaddingRight());
            setMeasuredDimension(finalW, resolveSize(totalH, heightMeasureSpec));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int width = r - l;
            int padL = getPaddingLeft();
            int padR = getPaddingRight();
            int availW = Math.max(0, width - padL - padR);
            int y = getPaddingTop();

            List<View> rowViews = new ArrayList<>();
            int rowW = 0;
            int rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                int cw = child.getMeasuredWidth();
                int ch = child.getMeasuredHeight();
                if (rowW > 0 && rowW + hGap + cw > availW) {
                    layoutRow(rowViews, y, rowH, padL, width - padR);
                    y += rowH + vGap;
                    rowViews.clear();
                    rowW = cw;
                    rowH = ch;
                    rowViews.add(child);
                } else {
                    if (rowW > 0) rowW += hGap;
                    rowW += cw;
                    rowH = Math.max(rowH, ch);
                    rowViews.add(child);
                }
            }
            if (!rowViews.isEmpty()) {
                layoutRow(rowViews, y, rowH, padL, width - padR);
            }
        }

        private void layoutRow(List<View> row, int y, int rowH, int leftEdge, int rightEdge) {
            if (rtl) {
                int x = rightEdge;
                for (View child : row) {
                    int cw = child.getMeasuredWidth();
                    int ch = child.getMeasuredHeight();
                    int top = y + (rowH - ch) / 2;
                    child.layout(x - cw, top, x, top + ch);
                    x -= cw + hGap;
                }
            } else {
                int x = leftEdge;
                for (View child : row) {
                    int cw = child.getMeasuredWidth();
                    int ch = child.getMeasuredHeight();
                    int top = y + (rowH - ch) / 2;
                    child.layout(x, top, x + cw, top + ch);
                    x += cw + hGap;
                }
            }
        }
    }

    /**
     * Self-contained dual-color Keyword Tag Editor:
     * <ul>
     *   <li>Single input box + {@code +} button: tap {@code +} (or Enter) adds red Blocked chips;
     *       long-press {@code +} adds green Whitelist exception chips.</li>
     *   <li>Blocked chips render directly above Whitelist chips.</li>
     *   <li>Tap any chip to remove it; long-press a chip to move it between Blocked and Whitelist.</li>
     * </ul>
     */
    static final class KeywordTagEditor {
        final LinearLayout root;
        final EditText inputEt;
        private final Context ctx;
        private final UiDesign.Palette p;
        private final Typeface mediumTf;
        private final boolean rtl;
        private final ImageView clearBtn;
        private final LinearLayout blockSection;
        private final TextView blockHeaderTv;
        private final WrapChipGroup blockGroup;
        private final LinearLayout whiteSection;
        private final TextView whiteHeaderTv;
        private final WrapChipGroup whiteGroup;
        private final List<String> blockTokens = new ArrayList<>();
        private final List<String> whiteTokens = new ArrayList<>();
        private final Runnable onChanged;
        private final Runnable onEmptyWhitelistHint;
        private boolean suppressWatcher = false;

        KeywordTagEditor(
                Context ctx,
                UiDesign.Palette p,
                Typeface mediumTf,
                boolean rtl,
                Runnable onChanged,
                Runnable onEmptyWhitelistHint) {
            this.ctx = ctx;
            this.p = p;
            this.mediumTf = mediumTf;
            this.rtl = rtl;
            this.onChanged = onChanged;
            this.onEmptyWhitelistHint = onEmptyWhitelistHint;

            root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);

            // Input row: [ Type a word or phrase... ] [ + ]
            LinearLayout inputRow = new LinearLayout(ctx);
            inputRow.setOrientation(LinearLayout.HORIZONTAL);
            inputRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            inputRow.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout inputPill = new LinearLayout(ctx);
            inputPill.setOrientation(LinearLayout.HORIZONTAL);
            inputPill.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            inputPill.setGravity(Gravity.CENTER_VERTICAL);
            inputPill.setMinimumHeight(dp(44));
            inputPill.setPadding(dp(12), dp(2), dp(8), dp(2));
            inputPill.setBackground(UiDesign.createInsetSurfaceDrawable(
                    p, dp(p.usesFloatingChrome ? 14f : 10f)));

            inputEt = new EditText(ctx);
            inputEt.setBackground(null);
            inputEt.setHint(Translator.get(Keys.FilterKeywordInputHint));
            inputEt.setTextColor(p.textPrimary);
            inputEt.setHintTextColor(p.textMuted);
            inputEt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            inputEt.setSingleLine(true);
            inputEt.setImeOptions(EditorInfo.IME_ACTION_DONE);
            inputEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            inputEt.setGravity((rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
            inputEt.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            inputEt.setPadding(dp(2), dp(8), dp(2), dp(8));

            clearBtn = new ImageView(ctx);
            clearBtn.setImageDrawable(UiDesign.UiIcons.closeIcon(p.textSecondary));
            clearBtn.setScaleType(ImageView.ScaleType.CENTER);
            clearBtn.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(14)));
            clearBtn.setVisibility(View.GONE);
            clearBtn.setOnClickListener(v -> inputEt.setText(""));

            LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(dp(28), dp(28));
            if (rtl) {
                clrLp.rightMargin = dp(4);
                inputPill.addView(clearBtn, clrLp);
                inputPill.addView(inputEt, etLp);
            } else {
                etLp.rightMargin = dp(4);
                inputPill.addView(inputEt, etLp);
                inputPill.addView(clearBtn, clrLp);
            }

            float addRadius = dp(p.usesFloatingChrome ? 13f : 10f);
            TextView addBtn = new TextView(ctx);
            addBtn.setText("+");
            addBtn.setTextColor(Color.WHITE);
            addBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
            addBtn.setTypeface(mediumTf);
            addBtn.setGravity(Gravity.CENTER);
            addBtn.setBackground(UiDesign.createPrimaryButtonDrawable(p, addRadius));
            addBtn.setForeground(UiDesign.createPillRippleOverlay(Color.argb(46, 255, 255, 255), addRadius));
            UiDesign.attachPressScale(addBtn);
            addBtn.setOnClickListener(v -> commitPendingInput(false));
            addBtn.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                String raw = inputEt.getText() != null ? inputEt.getText().toString().trim() : "";
                if (raw.isEmpty()) {
                    inputEt.requestFocus();
                    if (onEmptyWhitelistHint != null) onEmptyWhitelistHint.run();
                } else {
                    commitPendingInput(true);
                }
                return true;
            });

            LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(dp(44), dp(44));
            if (rtl) {
                addLp.rightMargin = dp(8);
                inputRow.addView(addBtn, addLp);
                inputRow.addView(inputPill, pillLp);
            } else {
                pillLp.rightMargin = dp(8);
                inputRow.addView(inputPill, pillLp);
                inputRow.addView(addBtn, addLp);
            }
            root.addView(inputRow, matchWrap());

            // Always-visible compact shortcut hint directly under input row
            TextView helperTv = new TextView(ctx);
            helperTv.setText(Translator.get(Keys.FilterKeywordHelper));
            helperTv.setTextColor(p.textMuted);
            helperTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            helperTv.setLineSpacing(dp(1.5f), 1f);
            helperTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            helperTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams hLp = matchWrap();
            hLp.topMargin = dp(6);
            root.addView(helperTv, hLp);

            inputEt.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override
                public void afterTextChanged(Editable s) {
                    if (suppressWatcher) return;
                    String txt = s != null ? s.toString() : "";
                    clearBtn.setVisibility(!txt.isEmpty() ? View.VISIBLE : View.GONE);
                    if (onChanged != null) onChanged.run();
                }
            });
            inputEt.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    commitPendingInput(false);
                    return true;
                }
                return false;
            });

            // Blocked keywords section (ON TOP, red-tinted)
            blockSection = new LinearLayout(ctx);
            blockSection.setOrientation(LinearLayout.VERTICAL);
            blockSection.setVisibility(View.GONE);

            blockHeaderTv = new TextView(ctx);
            blockHeaderTv.setTextColor(p.light ? BLOCK_FG_LIGHT : BLOCK_FG_DARK);
            blockHeaderTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            blockHeaderTv.setTypeface(mediumTf);
            blockHeaderTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            blockHeaderTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            blockSection.addView(blockHeaderTv, matchWrap());

            blockGroup = new WrapChipGroup(ctx, 6f, 6f, rtl);
            LinearLayout.LayoutParams bgLp = matchWrap();
            bgLp.topMargin = dp(5);
            blockSection.addView(blockGroup, bgLp);

            LinearLayout.LayoutParams bsLp = matchWrap();
            bsLp.topMargin = dp(10);
            root.addView(blockSection, bsLp);

            // Whitelist keywords section (DIRECTLY BELOW Blocked section, green-tinted)
            whiteSection = new LinearLayout(ctx);
            whiteSection.setOrientation(LinearLayout.VERTICAL);
            whiteSection.setVisibility(View.GONE);

            whiteHeaderTv = new TextView(ctx);
            whiteHeaderTv.setTextColor(p.light ? WHITE_FG_LIGHT : WHITE_FG_DARK);
            whiteHeaderTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            whiteHeaderTv.setTypeface(mediumTf);
            whiteHeaderTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            whiteHeaderTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            whiteSection.addView(whiteHeaderTv, matchWrap());

            whiteGroup = new WrapChipGroup(ctx, 6f, 6f, rtl);
            LinearLayout.LayoutParams wgLp = matchWrap();
            wgLp.topMargin = dp(5);
            whiteSection.addView(whiteGroup, wgLp);

            LinearLayout.LayoutParams wsLp = matchWrap();
            wsLp.topMargin = dp(10);
            root.addView(whiteSection, wsLp);
        }

        void setPatterns(String blockPattern, String whitelistPattern) {
            blockTokens.clear();
            whiteTokens.clear();
            blockTokens.addAll(MessageFilterConfig.parseKeywordTokens(blockPattern));
            for (String w : MessageFilterConfig.parseKeywordTokens(whitelistPattern)) {
                removeIgnoreCase(blockTokens, w);
                if (!containsIgnoreCase(whiteTokens, w)) {
                    whiteTokens.add(w);
                }
            }
            suppressWatcher = true;
            inputEt.setText("");
            suppressWatcher = false;
            clearBtn.setVisibility(View.GONE);
            rebuildChips();
            if (onChanged != null) onChanged.run();
        }

        void toggleBlockToken(String raw) {
            String trimmed = raw != null ? raw.trim() : "";
            if (trimmed.isEmpty()) return;
            if (removeIgnoreCase(blockTokens, trimmed)) {
                rebuildChips();
                if (onChanged != null) onChanged.run();
                return;
            }
            removeIgnoreCase(whiteTokens, trimmed);
            blockTokens.add(trimmed);
            rebuildChips();
            if (onChanged != null) onChanged.run();
        }

        void toggleWhitelistToken(String raw) {
            String trimmed = raw != null ? raw.trim() : "";
            if (trimmed.isEmpty()) return;
            if (removeIgnoreCase(whiteTokens, trimmed)) {
                rebuildChips();
                if (onChanged != null) onChanged.run();
                return;
            }
            removeIgnoreCase(blockTokens, trimmed);
            whiteTokens.add(trimmed);
            rebuildChips();
            if (onChanged != null) onChanged.run();
        }

        boolean hasBlockToken(String raw) {
            return raw != null && containsIgnoreCase(blockTokens, raw.trim());
        }

        boolean hasWhitelistToken(String raw) {
            return raw != null && containsIgnoreCase(whiteTokens, raw.trim());
        }

        /** Commits text in inputEt into either Blocked (red) or Whitelist (green) chip list. */
        void commitPendingInput(boolean asWhitelist) {
            String raw = inputEt.getText() != null ? inputEt.getText().toString() : "";
            List<String> parsed = MessageFilterConfig.parseKeywordTokens(raw);
            suppressWatcher = true;
            inputEt.setText("");
            suppressWatcher = false;
            clearBtn.setVisibility(View.GONE);
            boolean changed = false;
            List<String> target = asWhitelist ? whiteTokens : blockTokens;
            List<String> other = asWhitelist ? blockTokens : whiteTokens;
            for (String cand : parsed) {
                if (removeIgnoreCase(other, cand)) {
                    changed = true;
                }
                if (!containsIgnoreCase(target, cand)) {
                    target.add(cand);
                    changed = true;
                }
            }
            if (changed) {
                rebuildChips();
            }
            if (onChanged != null) onChanged.run();
        }

        /** Returns canonical joined blocked pattern, including any uncommitted text still in inputEt. */
        String getBlockPatternIncludingPending() {
            List<String> all = new ArrayList<>(blockTokens);
            String pending = inputEt.getText() != null ? inputEt.getText().toString().trim() : "";
            if (!pending.isEmpty()) {
                for (String cand : MessageFilterConfig.parseKeywordTokens(pending)) {
                    if (!containsIgnoreCase(whiteTokens, cand)) {
                        all.add(cand);
                    }
                }
            }
            return MessageFilterConfig.joinKeywordTokens(all);
        }

        String getWhitelistPattern() {
            return MessageFilterConfig.joinKeywordTokens(whiteTokens);
        }

        int getBlockCountIncludingPending() {
            return MessageFilterConfig.parseKeywordTokens(getBlockPatternIncludingPending()).size();
        }

        int getWhitelistCount() {
            return whiteTokens.size();
        }

        private void rebuildChips() {
            // Blocked chips (top)
            blockGroup.removeAllViews();
            if (blockTokens.isEmpty()) {
                blockSection.setVisibility(View.GONE);
            } else {
                blockSection.setVisibility(View.VISIBLE);
                blockHeaderTv.setText(String.format(Locale.getDefault(),
                        Translator.get(Keys.FilterBlockChipsTitle), blockTokens.size()));
                for (int i = 0; i < blockTokens.size(); i++) {
                    final String token = blockTokens.get(i);
                    blockGroup.addView(buildRemovableTagChip(
                            token,
                            false,
                            () -> {
                                if (removeIgnoreCase(blockTokens, token)) {
                                    rebuildChips();
                                    if (onChanged != null) onChanged.run();
                                }
                            },
                            () -> {
                                removeIgnoreCase(blockTokens, token);
                                if (!containsIgnoreCase(whiteTokens, token)) {
                                    whiteTokens.add(token);
                                }
                                rebuildChips();
                                if (onChanged != null) onChanged.run();
                            }));
                }
            }

            // Whitelist chips (directly below)
            whiteGroup.removeAllViews();
            if (whiteTokens.isEmpty()) {
                whiteSection.setVisibility(View.GONE);
            } else {
                whiteSection.setVisibility(View.VISIBLE);
                whiteHeaderTv.setText(String.format(Locale.getDefault(),
                        Translator.get(Keys.FilterWhitelistChipsTitle), whiteTokens.size()));
                for (int i = 0; i < whiteTokens.size(); i++) {
                    final String token = whiteTokens.get(i);
                    whiteGroup.addView(buildRemovableTagChip(
                            token,
                            true,
                            () -> {
                                if (removeIgnoreCase(whiteTokens, token)) {
                                    rebuildChips();
                                    if (onChanged != null) onChanged.run();
                                }
                            },
                            () -> {
                                removeIgnoreCase(whiteTokens, token);
                                if (!containsIgnoreCase(blockTokens, token)) {
                                    blockTokens.add(token);
                                }
                                rebuildChips();
                                if (onChanged != null) onChanged.run();
                            }));
                }
            }
        }

        private View buildRemovableTagChip(
                String text,
                boolean whitelist,
                Runnable onRemove,
                Runnable onFlipList) {
            int fg = whitelist
                    ? (p.light ? WHITE_FG_LIGHT : WHITE_FG_DARK)
                    : (p.light ? BLOCK_FG_LIGHT : BLOCK_FG_DARK);
            int bgCol = whitelist
                    ? (p.light ? WHITE_BG_LIGHT : WHITE_BG_DARK)
                    : (p.light ? BLOCK_BG_LIGHT : BLOCK_BG_DARK);
            int strokeCol = whitelist
                    ? (p.light ? WHITE_STROKE_LIGHT : WHITE_STROKE_DARK)
                    : (p.light ? BLOCK_STROKE_LIGHT : BLOCK_STROKE_DARK);

            LinearLayout chip = new LinearLayout(ctx);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPadding(dp(10), dp(5), dp(7), dp(5));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(14));
            bg.setColor(bgCol);
            bg.setStroke(Math.max(1, dp(0.85f)), strokeCol);
            chip.setBackground(bg);
            chip.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(14)));
            chip.setClipToOutline(true);
            UiDesign.attachPressScale(chip);

            TextView tv = new TextView(ctx);
            tv.setText(text);
            tv.setTextColor(fg);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tv.setTypeface(mediumTf);
            tv.setSingleLine(true);
            tv.setMaxWidth(dp(200));
            tv.setEllipsize(TextUtils.TruncateAt.END);

            TextView closeTv = new TextView(ctx);
            closeTv.setText("\u00D7");
            closeTv.setTextColor(fg);
            closeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            closeTv.setTypeface(mediumTf);
            closeTv.setGravity(Gravity.CENTER);
            closeTv.setPadding(dp(4), 0, dp(2), 0);

            if (rtl) {
                chip.addView(closeTv);
                chip.addView(tv);
            } else {
                chip.addView(tv);
                chip.addView(closeTv);
            }
            chip.setOnClickListener(v -> onRemove.run());
            chip.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                onFlipList.run();
                return true;
            });
            return chip;
        }

        private static boolean containsIgnoreCase(List<String> list, String cand) {
            String low = cand.toLowerCase(Locale.US);
            for (String existing : list) {
                if (existing.toLowerCase(Locale.US).equals(low)) return true;
            }
            return false;
        }

        private static boolean removeIgnoreCase(List<String> list, String cand) {
            String low = cand.toLowerCase(Locale.US);
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).toLowerCase(Locale.US).equals(low)) {
                    list.remove(i);
                    return true;
                }
            }
            return false;
        }

        private int dp(float v) {
            return CreditsSheet.dp(ctx, v);
        }

        private static LinearLayout.LayoutParams matchWrap() {
            return new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }
}
