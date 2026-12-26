package org.asciidoc.intellij.bibliography;

import com.intellij.openapi.module.Module;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.asciidoc.intellij.AsciiDocWrapper;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Collections;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * AP1 and AP3: The preview renders <code>cite:</code> macros and <code>bibliography::[]</code> with the default
 * style (APA) of citeproc-java. The fixture is on the real file system, as the preview reads files with java.io.
 */
public class AsciiDocBibliographyPreviewTest extends BasePlatformTestCase {

  private static final String BIB = """
    @article{Newell1991,
      author = {Newell, Allen},
      title = {Unified theories of cognition},
      year = {1991}
    }

    @book{Aa2017,
      author = {Aa, Bb},
      title = {A book},
      year = {2017}
    }
    """;

  private File base;
  private File pages;

  @Override
  public void tearDown() throws Exception {
    try {
      if (base != null) {
        FileUtil.delete(base);
      }
    } finally {
      super.tearDown();
    }
  }

  /**
   * Create an Antora component on the file system.
   *
   * @param attributes lines for <code>asciidoc.attributes</code> in the <code>antora.yml</code>
   * @param bib        content of the bibliography file, or null if there is none
   */
  private void component(String attributes, String bib) throws IOException {
    base = new File(System.getProperty("java.io.tmpdir"), "bibliography-preview-" + System.nanoTime());
    pages = new File(base, "modules/ROOT/pages");
    assertThat(pages.mkdirs()).isTrue();
    String antora = "name: test\nversion: ~\n" + (attributes.isEmpty() ? "" : "asciidoc:\n  attributes:\n" + attributes);
    Files.writeString(new File(base, "antora.yml").toPath(), antora, UTF_8);
    Files.writeString(new File(pages, "bibliography.adoc").toPath(), "= Bibliography\n\nbibliography::[]\n", UTF_8);
    if (bib != null) {
      Files.writeString(new File(base, "bibliography.bib").toPath(), bib, UTF_8);
    }
    VirtualFile baseVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base);
    assertThat(baseVf).isNotNull();
    VfsUtil.markDirtyAndRefresh(false, true, true, baseVf);
    Module module = myFixture.getModule();
    PsiTestUtil.addContentRoot(module, baseVf);
  }

  private String render(String text) {
    VirtualFile pagesVf = LocalFileSystem.getInstance().findFileByIoFile(pages);
    assertThat(pagesVf).isNotNull();
    AsciiDocWrapper wrapper = new AsciiDocWrapper(getProject(), pagesVf, null, "test.adoc");
    return wrapper.render(text, Collections.emptyList());
  }

  public void testCiteIsRenderedAsArrowAndApaCitation() throws Exception {
    component("", BIB);
    String html = render("A statement cite:[Newell1991] and cite:[Aa2017].\n");
    assertThat(html).contains("↳(Newell, 1991)").contains("↳(Aa, 2017)");
    assertThat(html).doesNotContain("cite:[").doesNotContain("<a ");
  }

  public void testCiteWithLocatorShowsTheCitation() throws Exception {
    component("", BIB);
    String html = render("A statement cite:[Newell1991, page=42].\n");
    assertThat(html).contains("↳(Newell, 1991");
    assertThat(html).doesNotContain("cite:[");
  }

  public void testCiteLinksToTheBibliographyPageIfConfigured() throws Exception {
    component("    bibliography-page: bibliography.adoc\n", BIB);
    String html = render("A statement cite:[Newell1991].\n");
    assertThat(html).containsPattern("<a href=\"bibliography.html#cite-Newell1991\">↳\\(Newell, 1991\\)</a>");
  }

  public void testCiteWithoutBibliographyPageIsNoLink() throws Exception {
    component("", BIB);
    String html = render("A statement cite:[Newell1991].\n");
    assertThat(html).doesNotContain("<a ").doesNotContain("href=");
  }

  public void testUnknownIdShowsAPlaceholder() throws Exception {
    component("", BIB);
    String html = render("A statement cite:[Unknown2020].\n");
    assertThat(html).contains("<span class=\"cite-unknown\">↳[Unknown2020?]</span>");
  }

  public void testMissingBibliographyFileShowsAPlaceholder() throws Exception {
    component("", null);
    String html = render("A statement cite:[Newell1991].\n");
    assertThat(html).contains("<span class=\"cite-unknown\">↳[Newell1991?]</span>");
  }

  public void testUsesTheDatabaseFromTheAntoraYaml() throws Exception {
    component("    bibliography-database: ./literatur.bib\n", null);
    Files.writeString(new File(base, "literatur.bib").toPath(), BIB, UTF_8);
    VfsUtil.markDirtyAndRefresh(false, true, true, LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base));
    String html = render("A statement cite:[Newell1991].\n");
    assertThat(html).contains("↳(Newell, 1991)");
  }

  public void testBibliographyListsAllEntries() throws Exception {
    component("", BIB);
    String html = render("bibliography::[]\n");
    assertThat(html).contains("<dt id=\"cite-Aa2017\">").contains("<dt id=\"cite-Newell1991\">");
    assertThat(html).contains("(Aa, 2017)").contains("(Newell, 1991)");
    assertThat(html).contains("A book").contains("Unified theories of cognition");
    assertThat(html.indexOf("cite-Aa2017")).isLessThan(html.indexOf("cite-Newell1991"));
    assertThat(html).doesNotContain("bibliography::[]");
  }

  public void testBibliographyWithoutFileShowsANote() throws Exception {
    component("", null);
    String html = render("bibliography::[]\n");
    assertThat(html).contains("Bibliography not found").doesNotContain("bibliography::[]");
  }

  public void testOutsideOfAntoraShowsPlaceholders() throws Exception {
    base = new File(System.getProperty("java.io.tmpdir"), "bibliography-preview-" + System.nanoTime());
    pages = base;
    assertThat(base.mkdirs()).isTrue();
    VirtualFile baseVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base);
    assertThat(baseVf).isNotNull();
    String html = render("cite:[Newell1991]\n\nbibliography::[]\n");
    assertThat(html).contains("↳[Newell1991?]").contains("Bibliography not found");
  }

  public void testPreviewIsStableWhenTheBibliographyChanges() throws Exception {
    component("", BIB);
    assertThat(render("cite:[Newell1991]\n")).contains("↳(Newell, 1991)");
    Files.writeString(new File(base, "bibliography.bib").toPath(), BIB.replace("year = {1991}", "year = {1999}"), UTF_8);
    VfsUtil.markDirtyAndRefresh(false, true, true, LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base));
    assertThat(render("cite:[Newell1991]\n")).contains("↳(Newell, 1999)");
  }
}
