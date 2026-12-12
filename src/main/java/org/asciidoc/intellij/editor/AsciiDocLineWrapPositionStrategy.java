package org.asciidoc.intellij.editor;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.GenericLineWrapPositionStrategy;
import com.intellij.openapi.editor.highlighter.HighlighterIterator;
import org.asciidoc.intellij.actions.asciidoc.AsciiDocTableAlignmentHints;
import org.asciidoc.intellij.lexer.AsciiDocTokenTypes;
import org.jetbrains.annotations.NotNull;

public final class AsciiDocLineWrapPositionStrategy extends GenericLineWrapPositionStrategy {
  private static final int MAX_SCAN_DISTANCE = 4096;

  @Override
  public boolean isSoftWrappingAllowed(@NotNull Editor editor, int offset) {
    if (!AsciiDocTableAlignmentHints.isEnabled()) {
      return true;
    }
    Document document = editor.getDocument();
    if (document.getTextLength() == 0) {
      return true;
    }
    int line = document.getLineNumber(Math.min(offset, document.getTextLength() - 1));
    int start = document.getLineStartOffset(line);
    int end = Math.min(document.getLineEndOffset(line), start + MAX_SCAN_DISTANCE);
    HighlighterIterator tokens = editor.getHighlighter().createIterator(start);
    while (!tokens.atEnd() && tokens.getStart() < end) {
      if (tokens.getTokenType() == AsciiDocTokenTypes.CELLSEPARATOR) {
        return false;
      }
      tokens.advance();
    }
    return true;
  }
}
