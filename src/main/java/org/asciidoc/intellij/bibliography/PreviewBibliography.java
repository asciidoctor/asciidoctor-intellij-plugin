package org.asciidoc.intellij.bibliography;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.asciidoc.intellij.asciidoc.AntoraReferenceAdapter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Access to the bibliography of the page that is currently rendered in the preview.
 */
final class PreviewBibliography {
  private PreviewBibliography() {
  }

  /**
   * The renderer for the bibliography of the Antora component of the current page.
   *
   * @return null if the page is not in an Antora module, or if there is no readable bibliography
   */
  static @Nullable BibliographyRenderer renderer() {
    Project project = AntoraReferenceAdapter.getProject();
    VirtualFile moduleDir = AntoraReferenceAdapter.getAntoraModuleDir();
    if (project == null || moduleDir == null) {
      return null;
    }
    VirtualFile file = ReadAction.computeBlocking(() -> AsciiDocBibliography.findFile(project, moduleDir));
    return file == null ? null : BibliographyRenderer.forFile(file);
  }

  static @NotNull String escape(@NotNull String text) {
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
  }
}
