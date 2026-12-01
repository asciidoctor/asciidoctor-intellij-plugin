package org.asciidoc.intellij.refactoring;

import com.intellij.openapi.editor.Document;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.util.containers.MultiMap;
import org.asciidoc.intellij.psi.AsciiDocFileReference;
import org.jetbrains.annotations.NotNull;

/**
 * Warn before a rename about references that use an attribute, as their text can't be updated and they will not resolve afterwards.
 */
final class AsciiDocRenameConflicts {
  private AsciiDocRenameConflicts() {
  }

  static void find(@NotNull PsiElement element, @NotNull MultiMap<PsiElement, String> conflicts) {
    for (PsiReference reference : ReferencesSearch.search(element).findAll()) {
      if (reference instanceof AsciiDocFileReference fileReference && fileReference.getValue().contains("{")) {
        PsiElement source = reference.getElement();
        PsiFile file = source.getContainingFile();
        String location = file.getName();
        Document document = PsiDocumentManager.getInstance(file.getProject()).getDocument(file);
        if (document != null) {
          location += ":" + (document.getLineNumber(source.getTextOffset()) + 1);
        }
        conflicts.putValue(source, "The reference '" + fileReference.getValue() + "' in " + location
          + " uses an attribute. It will not be updated and will not resolve to the new name.");
      }
    }
  }
}
