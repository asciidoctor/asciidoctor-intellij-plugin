package org.asciidoc.intellij.bibliography;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import org.asciidoc.intellij.asciidoc.AntoraReferenceAdapter;
import org.asciidoc.intellij.psi.AsciiDocUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Access to the bibliography of the page that is currently rendered in the preview. Like the details of the
 * Antora module, the header of the page is set while the page is rendered, as the extensions are shared.
 */
public final class PreviewBibliography {
  private static volatile Map<String, String> header = Map.of();

  private PreviewBibliography() {
  }

  /**
   * Set the text of the page that is rendered, or null when the rendering is done. The attributes in the header of
   * the page are read from the text and not from the document, as the attributes of the <code>antora.yml</code>
   * can't be overridden in the document. References to attributes in the values are expanded by this plugin.
   */
  public static void setPageText(@Nullable CharSequence text) {
    header = text == null ? Map.of() : AsciiDocBibliography.headerAttributes(text);
  }

  /**
   * Like {@link #setPageText(CharSequence)}, with the text of a file.
   */
  public static void setPageFile(@Nullable File file) {
    CharSequence text = null;
    if (file != null) {
      try {
        text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
      } catch (IOException | RuntimeException e) {
        // no attributes from the header
      }
    }
    setPageText(text);
  }

  /**
   * The renderer for the bibliography of the current page.
   *
   * @return null if there is no bibliography configured, or if it is not readable
   */
  static @Nullable BibliographyRenderer renderer() {
    Project project = AntoraReferenceAdapter.getProject();
    if (project == null) {
      return null;
    }
    VirtualFile moduleDir = AntoraReferenceAdapter.getAntoraModuleDir();
    File pageDir = AntoraReferenceAdapter.getFileBaseDir();
    String database = expanded(AsciiDocBibliography.DATABASE_ATTRIBUTE);
    VirtualFile file = ReadAction.computeBlocking(() -> AsciiDocBibliography.findFile(project, moduleDir,
      pageDir == null ? null : LocalFileSystem.getInstance().findFileByIoFile(pageDir), database));
    return file == null ? null : BibliographyRenderer.forFile(file);
  }

  /**
   * The value of an attribute in the header of the current page, with its references to attributes expanded.
   */
  private static @Nullable String expanded(String name) {
    Map<String, String> attributes = header;
    String value = attributes.get(name);
    if (value == null) {
      return null;
    }
    return AsciiDocBibliography.expand(value, attributes, builtIns());
  }

  private static Map<String, String> builtIns() {
    File dir = AntoraReferenceAdapter.getFileBaseDir();
    String name = AntoraReferenceAdapter.getFileName();
    if (dir == null || name == null) {
      return Map.of();
    }
    return AsciiDocBibliography.builtIns(FileUtil.toSystemIndependentName(new File(dir, name).getAbsolutePath()));
  }

  /**
   * The value of the attribute <code>bibliography-page</code> of the current page, which is a resource ID or a path.
   *
   * @return null if there is none
   */
  static @Nullable String page() {
    Project project = AntoraReferenceAdapter.getProject();
    if (project == null) {
      return null;
    }
    VirtualFile moduleDir = AntoraReferenceAdapter.getAntoraModuleDir();
    String page = expanded(AsciiDocBibliography.PAGE_ATTRIBUTE);
    Map<String, String> attributes = page == null ? Map.of() : Map.of(AsciiDocBibliography.PAGE_ATTRIBUTE, page);
    return ReadAction.computeBlocking(() -> AsciiDocBibliography.pageReference(project, moduleDir, attributes));
  }

  /**
   * Whether the value of the attribute <code>bibliography-page</code> is the page that is currently rendered.
   * The value is an absolute path, a path relative to the page, or a resource ID.
   */
  static boolean isCurrentPage(@NotNull String page) {
    Project project = AntoraReferenceAdapter.getProject();
    File dir = AntoraReferenceAdapter.getFileBaseDir();
    String name = AntoraReferenceAdapter.getFileName();
    if (project == null || dir == null || name == null) {
      return false;
    }
    String current = FileUtil.toCanonicalPath(new File(dir, name).getAbsolutePath());
    String value = FileUtil.toSystemIndependentName(page);
    if (AsciiDocBibliography.isAbsolute(value)) {
      return FileUtil.pathsEqual(current, FileUtil.toCanonicalPath(value));
    }
    List<String> candidates = new ArrayList<>();
    candidates.add(FileUtil.toCanonicalPath(new File(dir, value).getAbsolutePath()));
    VirtualFile moduleDir = AntoraReferenceAdapter.getAntoraModuleDir();
    if (moduleDir != null) {
      // a resource ID without a family is a page in the pages directory of the module
      candidates.add(FileUtil.toCanonicalPath(new File(moduleDir.getPath(), "pages/" + value).getAbsolutePath()));
      VirtualFile sourceDir = LocalFileSystem.getInstance().findFileByIoFile(dir);
      List<String> replaced = ReadAction.computeBlocking(
        () -> AsciiDocUtil.replaceAntoraPrefix(project, moduleDir, sourceDir, value, "page"));
      for (String path : replaced) {
        candidates.add(FileUtil.toCanonicalPath(path));
      }
    }
    return candidates.stream().anyMatch(candidate -> FileUtil.pathsEqual(current, candidate));
  }

  static @NotNull String escape(@NotNull String text) {
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
  }
}
