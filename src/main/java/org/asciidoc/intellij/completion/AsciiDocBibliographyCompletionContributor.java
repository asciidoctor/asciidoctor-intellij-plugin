package org.asciidoc.intellij.completion;

import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionProvider;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.util.ProcessingContext;
import org.asciidoc.intellij.bibliography.AsciiDocBibliography;
import org.asciidoc.intellij.bibliography.BibTexEntry;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Complete the identifier in a <code>cite:</code> macro with the entries of the bibliography.
 */
public class AsciiDocBibliographyCompletionContributor extends CompletionContributor {

  public AsciiDocBibliographyCompletionContributor() {
    extend(CompletionType.BASIC, PlatformPatterns.psiElement(), new CompletionProvider<>() {
      @Override
      protected void addCompletions(@NotNull CompletionParameters parameters, @NotNull ProcessingContext context,
                                    @NotNull CompletionResultSet result) {
        List<BibTexEntry> entries = AsciiDocBibliography.completionIds(parameters.getPosition(), parameters.getOffset(),
          parameters.getOriginalFile());
        if (entries.isEmpty()) {
          return;
        }
        CompletionResultSet withPrefix = result.withPrefixMatcher(prefix(parameters));
        for (BibTexEntry entry : entries) {
          withPrefix.addElement(LookupElementBuilder.create(entry.id()).withTypeText(entry.type(), true));
        }
      }
    });
  }

  /**
   * The text of the first attribute up to the caret. An identifier may contain characters like "-" or ":"
   * that the default prefix of the completion doesn't include.
   */
  private static String prefix(CompletionParameters parameters) {
    CharSequence text = parameters.getOriginalFile().getViewProvider().getContents();
    int offset = Math.min(parameters.getOffset(), text.length());
    int start = offset;
    while (start > 0 && text.charAt(start - 1) != '[' && text.charAt(start - 1) != ',') {
      start--;
    }
    return text.subSequence(start, offset).toString().stripLeading();
  }
}
