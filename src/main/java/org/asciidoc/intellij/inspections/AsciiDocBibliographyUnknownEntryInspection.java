package org.asciidoc.intellij.inspections;

import com.intellij.codeInspection.LocalInspectionToolSession;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.codeInspection.util.InspectionMessage;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import org.asciidoc.intellij.bibliography.AsciiDocBibliography;
import org.asciidoc.intellij.psi.AsciiDocInlineMacro;
import org.jetbrains.annotations.NotNull;

/**
 * Warn about identifiers in a <code>cite:</code> macro that are not in the bibliography.
 * Nothing is reported if there is no bibliography file, as the file might be provided in a different place at build time.
 */
public class AsciiDocBibliographyUnknownEntryInspection extends AsciiDocInspectionBase {

  @NotNull
  @Override
  protected AsciiDocVisitor buildAsciiDocVisitor(@NotNull ProblemsHolder holder, @NotNull LocalInspectionToolSession session) {
    return new AsciiDocVisitor() {
      @Override
      public void visitElement(@NotNull PsiElement o) {
        if (o instanceof AsciiDocInlineMacro macro && AsciiDocBibliography.isCite(macro)) {
          check(macro, holder);
        }
        super.visitElement(o);
      }
    };
  }

  private static void check(AsciiDocInlineMacro macro, ProblemsHolder holder) {
    TextRange range = AsciiDocBibliography.idRange(macro);
    if (range == null) {
      return;
    }
    VirtualFile file = AsciiDocBibliography.findFile(macro);
    if (file == null) {
      return;
    }
    String id = range.substring(macro.getText());
    if (AsciiDocBibliography.find(file, id) == null) {
      holder.registerProblem(macro, message(id), ProblemHighlightType.GENERIC_ERROR_OR_WARNING, range);
    }
  }

  private static @InspectionMessage String message(String id) {
    return "Unknown bibliography entry '" + id + "'";
  }
}
