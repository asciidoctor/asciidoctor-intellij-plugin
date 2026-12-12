package org.asciidoc.intellij.actions.asciidoc;

import com.intellij.codeInsight.hints.FactoryInlayHintsCollector;
import com.intellij.codeInsight.hints.ImmediateConfigurable;
import com.intellij.codeInsight.hints.InlayHintsCollector;
import com.intellij.codeInsight.hints.InlayHintsProvider;
import com.intellij.codeInsight.hints.InlayHintsSink;
import com.intellij.codeInsight.hints.NoSettings;
import com.intellij.codeInsight.hints.SettingsKey;
import com.intellij.codeInsight.hints.presentation.SpacePresentation;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.colors.EditorFontType;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import org.asciidoc.intellij.AsciiDocBundle;
import org.asciidoc.intellij.lexer.AsciiDocTokenTypes;
import org.asciidoc.intellij.psi.AsciiDocAttributeDeclaration;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JPanel;
import java.awt.FontMetrics;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class AsciiDocAttributeAlignmentHints implements InlayHintsProvider<NoSettings> {
  private static final SettingsKey<NoSettings> KEY = new SettingsKey<>("asciidoc.attribute.alignment");

  @Override
  public @NotNull SettingsKey<NoSettings> getKey() {
    return KEY;
  }

  @Override
  public @NotNull String getName() {
    return AsciiDocBundle.message("inlay.attribute.alignment.name");
  }

  @Override
  public @NotNull String getPreviewText() {
    return ":author: Ada\n:revision-date: today\n";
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
      @Override
      public boolean collect(@NotNull PsiElement element, @NotNull Editor currentEditor, @NotNull InlayHintsSink currentSink) {
        if (!(element instanceof PsiFile)) {
          return true;
        }
        Document document = currentEditor.getDocument();
        CharSequence text = document.getImmutableCharSequence();
        List<AsciiDocAttributeDeclaration> declarations = new ArrayList<>(
          PsiTreeUtil.findChildrenOfType(file, AsciiDocAttributeDeclaration.class));
        declarations.sort(Comparator.comparingInt(declaration -> declaration.getTextRange().getStartOffset()));
        FontMetrics metrics = currentEditor.getContentComponent()
          .getFontMetrics(currentEditor.getColorsScheme().getFont(EditorFontType.PLAIN));
        List<Entry> group = new ArrayList<>();
        PsiElement parent = null;
        int previousLine = -2;
        for (AsciiDocAttributeDeclaration declaration : declarations) {
          int start = declaration.getTextRange().getStartOffset();
          int line = document.getLineNumber(start);
          Entry entry = entry(declaration, document, text, metrics);
          if (entry == null || line != previousLine + 1 || declaration.getParent() != parent) {
            addGroup(group, currentEditor, currentSink);
            group.clear();
          }
          if (entry != null) {
            group.add(entry);
          }
          previousLine = line;
          parent = declaration.getParent();
        }
        addGroup(group, currentEditor, currentSink);
        return false;
      }
    };
  }

  private static @Nullable Entry entry(AsciiDocAttributeDeclaration declaration, Document document,
                                        CharSequence text, FontMetrics metrics) {
    ASTNode node = declaration.getNode();
    ASTNode end = node.findChildByType(AsciiDocTokenTypes.ATTRIBUTE_NAME_END);
    if (end == null || node.findChildByType(AsciiDocTokenTypes.ATTRIBUTE_UNSET) != null
      || node.findChildByType(AsciiDocTokenTypes.ATTRIBUTE_CONTINUATION) != null
      || node.findChildByType(AsciiDocTokenTypes.ATTRIBUTE_CONTINUATION_LEGACY) != null) {
      return null;
    }
    int start = declaration.getTextRange().getStartOffset();
    int line = document.getLineNumber(start);
    int lineStart = document.getLineStartOffset(line);
    int lineEnd = document.getLineEndOffset(line);
    if (start != lineStart || declaration.getTextRange().getEndOffset() > lineEnd) {
      return null;
    }
    int valueStart = end.getTextRange().getEndOffset();
    while (valueStart < lineEnd && text.charAt(valueStart) == ' ') {
      valueStart++;
    }
    if (valueStart == end.getTextRange().getEndOffset() || valueStart == lineEnd || text.charAt(valueStart) == '\t') {
      return null;
    }
    return new Entry(valueStart, metrics.stringWidth(text.subSequence(lineStart, valueStart).toString()));
  }

  private static void addGroup(List<Entry> group, Editor editor, InlayHintsSink sink) {
    if (group.size() < 2) {
      return;
    }
    int maxWidth = group.stream().mapToInt(Entry::width).max().orElse(0);
    if (editor.getSoftWrapModel().isSoftWrappingEnabled()) {
      Document document = editor.getDocument();
      CharSequence text = document.getImmutableCharSequence();
      FontMetrics metrics = editor.getContentComponent().getFontMetrics(editor.getColorsScheme().getFont(EditorFontType.PLAIN));
      int availableWidth = editor.getContentComponent().getWidth();
      for (Entry entry : group) {
        int line = document.getLineNumber(entry.offset());
        int start = document.getLineStartOffset(line);
        int end = document.getLineEndOffset(line);
        int width = metrics.stringWidth(text.subSequence(start, end).toString()) + maxWidth - entry.width();
        if (!editor.getSoftWrapModel().getSoftWrapsForRange(start, end).isEmpty()
          || availableWidth > 0 && width + editor.getLineHeight() >= availableWidth) {
          return;
        }
      }
    }
    for (Entry entry : group) {
      int padding = maxWidth - entry.width();
      if (padding > 0) {
        sink.addInlineElement(entry.offset(), true, new SpacePresentation(padding, editor.getLineHeight()), false);
      }
    }
  }

  private record Entry(int offset, int width) {
  }
}
