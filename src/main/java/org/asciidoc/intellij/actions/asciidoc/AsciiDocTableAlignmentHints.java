package org.asciidoc.intellij.actions.asciidoc;

import com.intellij.codeInsight.hints.FactoryInlayHintsCollector;
import com.intellij.codeInsight.hints.ImmediateConfigurable;
import com.intellij.codeInsight.hints.InlayHintsCollector;
import com.intellij.codeInsight.hints.InlayHintsProvider;
import com.intellij.codeInsight.hints.InlayHintsSink;
import com.intellij.codeInsight.hints.InlayHintsSettings;
import com.intellij.codeInsight.hints.NoSettings;
import com.intellij.codeInsight.hints.SettingsKey;
import com.intellij.codeInsight.hints.presentation.SpacePresentation;
import com.intellij.openapi.application.ApplicationInfo;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.FoldRegion;
import com.intellij.openapi.editor.colors.EditorFontType;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import org.asciidoc.intellij.AsciiDocBundle;
import org.asciidoc.intellij.AsciiDocLanguage;
import org.asciidoc.intellij.psi.AsciiDocBlock;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JPanel;
import java.awt.FontMetrics;
import java.util.List;

public final class AsciiDocTableAlignmentHints implements InlayHintsProvider<NoSettings> {
  private static final SettingsKey<NoSettings> KEY = new SettingsKey<>("asciidoc.table.alignment");

  public static boolean isEnabled() {
    return InlayHintsSettings.instance().hintsShouldBeShown(KEY, AsciiDocLanguage.INSTANCE);
  }

  public static boolean supportsUnwrappedTables() {
    return ApplicationInfo.getInstance().getBuild().getBaselineVersion() >= 263;
  }

  @Override
  public @NotNull SettingsKey<NoSettings> getKey() {
    return KEY;
  }

  @Override
  public @NotNull String getName() {
    return AsciiDocBundle.message("inlay.table.alignment.name");
  }

  @Override
  public @NotNull String getPreviewText() {
    return "|===\n|Short |First\n|Longer text |Second\n|===\n";
  }

  @Override
  public @NotNull NoSettings createSettings() {
    return new NoSettings();
  }

  @Override
  public @NotNull ImmediateConfigurable createConfigurable(@NotNull NoSettings settings) {
    return listener -> new JPanel();
  }

  @Override
  public @Nullable InlayHintsCollector getCollectorFor(@NotNull PsiFile file, @NotNull Editor editor,
                                                        @NotNull NoSettings settings, @NotNull InlayHintsSink sink) {
    return new FactoryInlayHintsCollector(editor) {
      private String text;

      @Override
      public boolean collect(@NotNull PsiElement element, @NotNull Editor currentEditor, @NotNull InlayHintsSink currentSink) {
        if (!(element instanceof AsciiDocBlock block) || block.getType() != AsciiDocBlock.Type.TABLE) {
          return true;
        }
        if (!supportsUnwrappedTables() && currentEditor.getSoftWrapModel().isSoftWrappingEnabled()
          && !currentEditor.getSoftWrapModel().getSoftWrapsForRange(element.getTextRange().getStartOffset(),
          element.getTextRange().getEndOffset()).isEmpty()) {
          return true;
        }
        for (FoldRegion region : currentEditor.getFoldingModel().getAllFoldRegions()) {
          if (!region.isExpanded() && region.getStartOffset() < element.getTextRange().getEndOffset()
            && region.getEndOffset() > element.getTextRange().getStartOffset()) {
            return true;
          }
        }
        if (text == null) {
          text = file.getText();
        }
        AsciiDocTable table = AsciiDocTable.parseForAlignment(element, text);
        if (table == null) {
          return true;
        }
        List<int[]> rows = table.alignmentRows(text);
        if (rows == null || rows.size() < 2) {
          return true;
        }
        FontMetrics metrics = currentEditor.getContentComponent()
          .getFontMetrics(currentEditor.getColorsScheme().getFont(EditorFontType.PLAIN));
        int[] widths = new int[rows.get(0).length - 1];
        for (int[] row : rows) {
          for (int c = 0; c < widths.length; c++) {
            widths[c] = Math.max(widths[c], metrics.stringWidth(text.substring(row[c], row[c + 1])));
          }
        }
        if (!supportsUnwrappedTables() && currentEditor.getSoftWrapModel().isSoftWrappingEnabled()) {
          int availableWidth = currentEditor.getContentComponent().getWidth();
          for (int[] row : rows) {
            int line = currentEditor.getDocument().getLineNumber(row[0]);
            int start = currentEditor.getDocument().getLineStartOffset(line);
            int end = currentEditor.getDocument().getLineEndOffset(line);
            int width = metrics.stringWidth(text.substring(start, end));
            for (int c = 0; c < widths.length; c++) {
              width += widths[c] - metrics.stringWidth(text.substring(row[c], row[c + 1]));
            }
            if (availableWidth > 0 && width + currentEditor.getLineHeight() >= availableWidth) {
              return true;
            }
          }
        }
        for (int[] row : rows) {
          for (int c = 0; c < widths.length; c++) {
            int padding = widths[c] - metrics.stringWidth(text.substring(row[c], row[c + 1]));
            if (padding > 0) {
              currentSink.addInlineElement(row[c + 1], true,
                new SpacePresentation(padding, currentEditor.getLineHeight()), false);
            }
          }
        }
        return true;
      }
    };
  }
}
