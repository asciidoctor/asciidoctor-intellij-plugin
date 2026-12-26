package org.asciidoc.intellij.bibliography;

import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReferenceBase;
import org.asciidoc.intellij.psi.AsciiDocInlineMacro;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Reference from the identifier in a <code>cite:</code> macro to the entry in the bibliography.
 * The reference is soft: an unknown identifier is reported by an inspection and not as an unresolved reference.
 */
public class AsciiDocBibliographyReference extends PsiReferenceBase<AsciiDocInlineMacro> {

  public AsciiDocBibliographyReference(@NotNull AsciiDocInlineMacro element, @NotNull TextRange range) {
    super(element, range, true);
  }

  @Override
  public @Nullable PsiElement resolve() {
    VirtualFile file = AsciiDocBibliography.findFile(getElement());
    if (file == null) {
      return null;
    }
    BibTexEntry entry = AsciiDocBibliography.find(file, getValue());
    if (entry == null) {
      return null;
    }
    return new AsciiDocBibliographyEntryElement(getElement().getProject(), file, entry);
  }

  @Override
  public Object @NotNull [] getVariants() {
    // the completion is provided by AsciiDocBibliographyCompletionContributor, as the reference doesn't exist for an empty identifier
    return EMPTY_ARRAY;
  }
}
