package org.asciidoc.intellij;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.asciidoc.intellij.asciidoc.AntoraReferenceAdapter;
import org.asciidoc.intellij.editor.AsciiDocHtmlPanel;
import org.asciidoc.intellij.editor.jcef.AsciiDocJCEFHtmlPanelProvider;
import org.asciidoc.intellij.settings.AsciiDocApplicationSettings;
import org.asciidoc.intellij.settings.AsciiDocPreviewSettings;
import org.asciidoc.intellij.ui.SplitFileEditor;
import org.asciidoctor.SafeMode;
import org.junit.Assert;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Alexander Schwartz 2018
 */
public class AsciiDocWrapperTest extends BasePlatformTestCase {

  public void testAttributeReferencesInAttributeValuesAreResolved() {
    Map<String, String> values = new HashMap<>();
    values.put("fleetmanager-version", "1.0.0");
    values.put("fleetmanager-arm-file", "fleetmanager-arm64-{fleetManager-version}.tar");
    values.put("a", "{b}");
    values.put("b", "{a}");
    assertThat(AsciiDocWrapper.resolveAttributeReferences("fleetmanager-arm64-{fleetManager-version}.tar", values, 0))
      .isEqualTo("fleetmanager-arm64-1.0.0.tar");
    assertThat(AsciiDocWrapper.resolveAttributeReferences("{fleetmanager-arm-file}", values, 0))
      .isEqualTo("fleetmanager-arm64-1.0.0.tar");
    assertThat(AsciiDocWrapper.resolveAttributeReferences("{unknown} and \\{fleetmanager-version}", values, 0))
      .isEqualTo("{unknown} and \\{fleetmanager-version}");
    // must terminate for circular references
    assertThat(AsciiDocWrapper.resolveAttributeReferences("{a}", values, 0)).contains("{");
  }
  private final Logger log = Logger.getInstance(AsciiDocWrapperTest.class);

  private AsciiDocWrapper asciidocWrapper;

  @Override
  public void setUp() throws Exception {
    super.setUp();
    asciidocWrapper = new AsciiDocWrapper(getProject(), LocalFileSystem.getInstance().findFileByIoFile(new File(System.getProperty("java.io.tmpdir"))), null, "test");
  }

  @Override
  protected String getTestDataPath() {
    return new File("build/resources/test/testData/psi").getAbsolutePath();
  }

  public void testExtensionHashIncludesCompleteFilesInSubdirectories() throws Exception {
    File base = FileUtil.createTempDirectory("extension-digest", null);
    try {
      File extension = new File(base, "extension.rb");
      File subdirectory = new File(base, "nested");
      assertThat(subdirectory.mkdir()).isTrue();
      File nested = new File(subdirectory, "data.bin");
      byte[] extensionBytes = new byte[17000];
      byte[] nestedBytes = new byte[20000];
      for (int i = 0; i < extensionBytes.length; i++) {
        extensionBytes[i] = (byte) i;
      }
      for (int i = 0; i < nestedBytes.length; i++) {
        nestedBytes[i] = (byte) (i * 3);
      }
      Files.write(extension.toPath(), extensionBytes);
      Files.write(nested.toPath(), nestedBytes);

      MessageDigest expected = MessageDigest.getInstance("MD5");
      expected.update(base.getPath().getBytes(UTF_8));
      expected.update(extensionBytes);
      expected.update(nestedBytes);
      assertThat(asciidocWrapper.calcMd(base.getPath(), Collections.singletonList(extension.getPath())))
        .isEqualTo(HexFormat.of().formatHex(expected.digest()));
    } finally {
      FileUtil.delete(base);
    }
  }

  // A Kroki-enabled preview settings instance (default kroki.io server); used by the render-level tests.
  private static AsciiDocPreviewSettings krokiEnabledSettings() {
    return new AsciiDocPreviewSettings(
      SplitFileEditor.SplitEditorLayout.SPLIT,
      AsciiDocJCEFHtmlPanelProvider.INFO,
      AsciiDocHtmlPanel.PreviewTheme.INTELLIJ,
      SafeMode.UNSAFE,
      new HashMap<>(),
      true, true, true, "", "",
      true, true,
      true,   // enableKroki
      "",     // krokiUrl -> default https://kroki.io
      true, true, true, 1, false, "", null);
  }

  // Regression test for #516: resolveAntoraResourcePath turns an Antora resource id (the form used as a
  // Kroki diagram target and inside PlantUML !include, including the empty-module ":example$..." form)
  // into a local path within the current Antora module. kroki-antora.rb relies on this so that
  // plantuml::example$...[] and !include example$... resolve in the preview. Reuses the antoraModule
  // fixture that the resolution tests in AsciiDocPsiTest also use.
  public void testShouldResolveAntoraExampleResourceId() {
    VirtualFile root = myFixture.copyDirectoryToProject("antoraModule", "antoraModule");
    VirtualFile moduleDir = root.findFileByRelativePath("componentV1/modules/ROOT");
    assertThat(moduleDir).isNotNull();
    AntoraReferenceAdapter.setAntoraDetails(getProject(), moduleDir, new File(moduleDir.getPath() + "/pages"), "test.adoc");
    try {
      String resolved = AntoraReferenceAdapter.resolveAntoraResourcePath("example$example.txt");
      assertThat(resolved).withFailMessage("example$ id should resolve to a local path").isNotNull();
      assertThat(resolved.replace('\\', '/')).endsWith("componentV1/modules/ROOT/examples/example.txt");

      // Antora may present a family-only id in its empty-module form ":example$..."
      assertThat(AntoraReferenceAdapter.resolveAntoraResourcePath(":example$example.txt")).isEqualTo(resolved);

      // not an Antora resource id (no family prefix) / a URL -> null, so the caller keeps the original target
      assertThat(AntoraReferenceAdapter.resolveAntoraResourcePath("example.txt")).isNull();
      assertThat(AntoraReferenceAdapter.resolveAntoraResourcePath("https://example.com/example.txt")).isNull();
    } finally {
      AntoraReferenceAdapter.setAntoraDetails(null, null, null, null);
    }
  }

  // #1968: a relative imagesoutdir must be resolved against the document, not the working directory of the IDE
  public void testShouldWriteDiagramsToRelativeImagesOutDirWhenExportingHtml() throws Exception {
    File base = new File(System.getProperty("java.io.tmpdir"), "imagesoutdir-" + System.nanoTime());
    assertThat(base.mkdirs()).isTrue();
    File adoc = new File(base, "diagram.adoc");
    Files.writeString(adoc.toPath(), ":imagesoutdir: images\n:imagesdir: images\n\n[plantuml,target=my-diagram,format=png]\n----\nAlice -> Bob: Hi\n----\n", UTF_8);
    VirtualFile baseVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base);
    assertThat(baseVf).isNotNull();
    try {
      AsciiDocWrapper wrapper = new AsciiDocWrapper(getProject(), baseVf, null, "diagram.adoc");
      assertThat(wrapper.convertTo(adoc, "", Collections.emptyList(), AsciiDocWrapper.FileType.HTML)).isTrue();
      assertThat(new File(base, "images/my-diagram.png")).exists();
    } finally {
      FileUtil.delete(base);
    }
  }

  // End-to-end: with Kroki enabled, a plantuml:: block macro whose target is an Antora example$ resource
  // (which itself has a relative !include, resolved by the Kroki extension's preprocessor) renders through the
  // full pipeline and yields a Kroki image URL whose diagram text contains the included file; the placeholder
  // cases (unresolvable target, missing include file, kroki-preview-placeholder) are covered on the same fixture.
  // The fixture lives on the real filesystem (Kroki reads diagram files via java.io, which can't see the
  // in-memory test VFS) and is registered as a project content root so its antora.yml gets indexed
  // (Antora resolution looks modules up via the project index).
  public void testShouldRenderAntoraExampleDiagramViaKroki() throws Exception {
    File base = new File(System.getProperty("java.io.tmpdir"), "krokiE2E-" + System.nanoTime());
    File examples = new File(base, "modules/ROOT/examples");
    File pages = new File(base, "modules/ROOT/pages");
    assertThat(examples.mkdirs()).isTrue();
    assertThat(pages.mkdirs()).isTrue();
    Files.writeString(new File(base, "antora.yml").toPath(), "name: e2e\nversion: ~\n", UTF_8);
    Files.writeString(new File(examples, "layout.puml").toPath(),
      "@startuml\nhide circle\nskinparam backgroundColor #EEEBDC\n@enduml\n", UTF_8);
    Files.writeString(new File(examples, "model.puml").toPath(),
      "@startuml\n!include layout.puml\nclass FromExampleInclude\n@enduml\n", UTF_8);
    File deep = new File(examples, "nested/deep");
    assertThat(deep.mkdirs()).isTrue();
    Files.writeString(new File(deep, "nested.puml").toPath(),
      "@startuml\n!include ../../layout.puml\nclass FromNestedInclude\n@enduml\n", UTF_8);
    Files.writeString(new File(examples, "broken.puml").toPath(),
      "@startuml\n!include missing-layout.puml\nclass FromMissingInclude\n@enduml\n", UTF_8);
    VirtualFile baseVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base);
    assertThat(baseVf).isNotNull();
    VfsUtil.markDirtyAndRefresh(false, true, true, baseVf);
    Module module = myFixture.getModule();
    PsiTestUtil.addContentRoot(module, baseVf);
    AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(krokiEnabledSettings());
    try {
      VirtualFile pagesVf = LocalFileSystem.getInstance().findFileByIoFile(pages);
      assertThat(pagesVf).isNotNull();
      AsciiDocWrapper wrapper = new AsciiDocWrapper(getProject(), pagesVf, null, "diagram.adoc");
      String html = wrapper.render("plantuml::example$model.puml[]\n", Collections.emptyList());
      assertThat(html)
        .withFailMessage("expected a Kroki PlantUML image (example$ target resolved, relative include inlined): %s", html)
        .contains("https://kroki.io/plantuml/");
      Matcher m = Pattern.compile("https://kroki.io/plantuml/(?:svg|png)/([A-Za-z0-9_-]+)").matcher(html);
      assertThat(m.find()).isTrue();
      Inflater inflater = new Inflater();
      inflater.setInput(Base64.getUrlDecoder().decode(m.group(1)));
      byte[] buffer = new byte[8192];
      String diagram = new String(buffer, 0, inflater.inflate(buffer), UTF_8);
      assertThat(diagram).contains("FromExampleInclude").contains("hide circle").doesNotContain("!include");

      // an unresolvable example$ target yields a placeholder naming the target instead of an error paragraph
      String missing = wrapper.render("plantuml::example$missing.puml[]\n", Collections.emptyList());
      assertThat(missing)
        .withFailMessage("expected a placeholder for the unresolvable target: %s", missing)
        .contains("class=\"kroki-placeholder\"")
        .contains("plantuml diagram not rendered")
        .contains("plantuml::example$missing.puml[]")
        .contains("modules/ROOT/examples/missing.puml")
        .doesNotContain("kroki-placeholder-open") // nothing to open: the file does not exist
        .doesNotContain("Unresolved block macro")
        .doesNotContain("https://kroki.io/plantuml/");

      // a diagram two directories deep reaching the shared layout with ../../ (the real-world tree layout)
      String nested = wrapper.render("plantuml::example$nested/deep/nested.puml[]\n", Collections.emptyList());
      Matcher mn = Pattern.compile("https://kroki.io/plantuml/(?:svg|png)/([A-Za-z0-9_-]+)").matcher(nested);
      assertThat(mn.find()).withFailMessage("expected a Kroki URL for the nested diagram: %s", nested).isTrue();
      Inflater inflaterNested = new Inflater();
      inflaterNested.setInput(Base64.getUrlDecoder().decode(mn.group(1)));
      byte[] bufferNested = new byte[8192];
      String nestedDiagram = new String(bufferNested, 0, inflaterNested.inflate(bufferNested), UTF_8);
      assertThat(nestedDiagram).contains("FromNestedInclude").contains("hide circle").doesNotContain("!include");

      // an include the preprocessor could not resolve (missing file) must not be sent to the server (PlantUML
      // there silently drops the line and renders a degraded diagram): placeholder naming it, with an open link
      String broken = wrapper.render("plantuml::example$broken.puml[]\n", Collections.emptyList());
      assertThat(broken)
        .withFailMessage("expected a placeholder for the missing include: %s", broken)
        .contains("class=\"kroki-placeholder\"")
        .contains("Cannot resolve PlantUML include: missing-layout.puml")
        .contains(">Open broken.puml<")
        .doesNotContain("https://kroki.io/plantuml/");

      // a delimited block resolves a relative include against the directory of its file, not the working directory
      Files.writeString(new File(pages, "sibling.puml").toPath(), "@startuml\nclass FromSiblingInclude\n@enduml\n", UTF_8);
      String sibling = wrapper.render("[plantuml]\n....\n@startuml\n!include sibling.puml\n@enduml\n....\n", Collections.emptyList());
      assertThat(sibling)
        .withFailMessage("expected the sibling include to be resolved: %s", sibling)
        .doesNotContain("kroki-placeholder")
        .contains("https://kroki.io/plantuml/");

      // a delimited block names the reason as well, not only that the diagram could not be rendered
      String inline = wrapper.render("[plantuml]\n....\n@startuml\n!include missing-inline.puml\n@enduml\n....\n", Collections.emptyList());
      assertThat(inline)
        .withFailMessage("expected a placeholder naming the reason: %s", inline)
        .contains("class=\"kroki-placeholder\"")
        .contains("Cannot resolve PlantUML include: missing-inline.puml")
        .doesNotContain("Diagram could not be rendered");

      // with the kroki-preview-placeholder attribute set, a resolvable diagram becomes a placeholder linking to
      // its source file and the Kroki server is not contacted
      String placeholder = wrapper.render(":kroki-preview-placeholder:\n\nplantuml::example$model.puml[]\n", Collections.emptyList());
      assertThat(placeholder)
        .withFailMessage("expected a placeholder with an open link for the diagram source: %s", placeholder)
        .contains("class=\"kroki-placeholder\"")
        .contains("class=\"kroki-placeholder-open\"")
        .contains("modules/ROOT/examples/model.puml\"")
        .contains(">Open model.puml<")
        .doesNotContain("https://kroki.io/plantuml/");

      // a self-hosted Kroki server may provide includes that don't exist locally (#2163)
      String custom = wrapper.render(":kroki-server-url: http://localhost:8000\n\n[plantuml]\n....\n@startuml\n!include azure/bastion.puml\n@enduml\n....\n", Collections.emptyList());
      assertThat(custom)
        .withFailMessage("expected the diagram to be sent to the custom server: %s", custom)
        .doesNotContain("kroki-placeholder")
        .contains("http://localhost:8000/plantuml/");
    } finally {
      AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(AsciiDocPreviewSettings.DEFAULT);
      PsiTestUtil.removeContentEntry(module, baseVf);
      FileUtil.delete(base);
    }
  }

  // The source location of a block starting on the last line of an include must point to the included file,
  // otherwise clicking it in the preview doesn't open the included file (#1018)
  public void testShouldKeepSourceFileForLastLineOfInclude() throws Exception {
    File base = new File(System.getProperty("java.io.tmpdir"), "include-source-" + System.nanoTime());
    File partials = new File(base, "modules/ROOT/partials");
    File pages = new File(base, "modules/ROOT/pages");
    assertThat(partials.mkdirs()).isTrue();
    assertThat(pages.mkdirs()).isTrue();
    Files.writeString(new File(base, "antora.yml").toPath(), "name: e2e\nversion: ~\n", UTF_8);
    Files.writeString(new File(pages, "page.adoc").toPath(), "x\n", UTF_8);
    Files.writeString(new File(partials, "p.adoc").toPath(),
      "intro\n\n// tag::a[]\nfirst para\n\nlast para\n// end::a[]\n\nafter\n", UTF_8);
    VirtualFile baseVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base);
    assertThat(baseVf).isNotNull();
    VfsUtil.markDirtyAndRefresh(false, true, true, baseVf);
    PsiTestUtil.addContentRoot(myFixture.getModule(), baseVf);
    try {
      VirtualFile pagesVf = LocalFileSystem.getInstance().findFileByIoFile(pages);
      AsciiDocWrapper wrapper = new AsciiDocWrapper(getProject(), pagesVf, null, "page.adoc");
      String partial = new File(partials, "p.adoc").getPath();
      String html = wrapper.render("text\n\ninclude::partial$p.adoc[tags=a]\n\nend\n", Collections.emptyList());
      assertThat(html)
        .contains("data-line-stdin-1")
        .contains("data-line-" + partial + "-4")
        .contains("data-line-" + partial + "-6")
        .contains("data-line-stdin-5");
      html = wrapper.render("text\n\ninclude::partial$p.adoc[]\n\nend\n", Collections.emptyList());
      assertThat(html).contains("data-line-" + partial + "-9");
    } finally {
      PsiTestUtil.removeContentEntry(myFixture.getModule(), baseVf);
      FileUtil.delete(base);
    }
  }

  public void testShouldIncludeFreemarkerTemplatesNeutralized() throws Exception {
    File base = new File(System.getProperty("java.io.tmpdir"), "freemarker-include-" + System.nanoTime());
    File guides = new File(base, "guides");
    File partials = new File(base, "partials");
    assertThat(guides.mkdirs()).isTrue();
    assertThat(partials.mkdirs()).isTrue();
    Files.writeString(new File(partials, "p.adoc").toPath(),
      "<#import \"/templates/x.adoc\" as x>\n. partial one\n\n<#if a>\n. partial two\n</#if>\n", UTF_8);
    VirtualFile baseVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base);
    assertThat(baseVf).isNotNull();
    PsiTestUtil.addContentRoot(myFixture.getModule(), baseVf);
    try {
      VirtualFile guidesVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(guides);
      assertThat(guidesVf).isNotNull();
      AsciiDocWrapper wrapper = new AsciiDocWrapper(getProject(), guidesVf, null, "guide.adoc");
      String html = wrapper.render("<#import \"/templates/x.adoc\" as x>\n<#include \"/partials/p.adoc\" />\n", Collections.emptyList());
      assertThat(html).contains("partial one").contains("partial two").doesNotContain("&lt;#");
      String outside = wrapper.render("<#import \"/templates/x.adoc\" as x>\ninclude::freemarker:" + new File(base.getParentFile(), "outside.adoc").getPath() + "[]\n", Collections.emptyList());
      assertThat(outside).contains("outside of the project");
    } finally {
      PsiTestUtil.removeContentEntry(myFixture.getModule(), baseVf);
      FileUtil.delete(base);
    }
  }

  public void testShouldExportFreemarkerTemplatesNeutralized() throws Exception {
    File base = new File(System.getProperty("java.io.tmpdir"), "freemarker-export-" + System.nanoTime());
    File guides = new File(base, "guides");
    File partials = new File(base, "partials");
    assertThat(guides.mkdirs()).isTrue();
    assertThat(partials.mkdirs()).isTrue();
    Files.writeString(new File(partials, "p.adoc").toPath(), "<#if a>\n. partial one\n</#if>\n", UTF_8);
    File guide = new File(guides, "guide.adoc");
    Files.writeString(guide.toPath(), "<#import \"/templates/x.adoc\" as x>\n= Title\n\n. first\n<#include \"/partials/p.adoc\" />\n. second\n", UTF_8);
    VirtualFile baseVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base);
    assertThat(baseVf).isNotNull();
    PsiTestUtil.addContentRoot(myFixture.getModule(), baseVf);
    try {
      VirtualFile guidesVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(guides);
      assertThat(guidesVf).isNotNull();
      AsciiDocWrapper wrapper = new AsciiDocWrapper(getProject(), guidesVf, null, "guide.adoc");
      assertThat(wrapper.convertTo(guide, "", Collections.emptyList(), AsciiDocWrapper.FileType.HTML)).isTrue();
      String html = Files.readString(new File(guides, "guide.html").toPath(), UTF_8);
      assertThat(html).contains("partial one").contains("second").doesNotContain("&lt;#");
    } finally {
      PsiTestUtil.removeContentEntry(myFixture.getModule(), baseVf);
      FileUtil.delete(base);
    }
  }

  public void testShouldExportIncludeWithAttributeInPlainDocument() throws Exception {
    File base = new File(System.getProperty("java.io.tmpdir"), "export-include-" + System.nanoTime());
    File sub = new File(base, "sub");
    assertThat(sub.mkdirs()).isTrue();
    Files.writeString(new File(base, "part.adoc").toPath(), "Hello from part\n", UTF_8);
    File doc = new File(sub, "doc.adoc");
    Files.writeString(doc.toPath(), "= Doc\n:partsdir: ..\n\ninclude::{partsdir}/part.adoc[]\n", UTF_8);
    VirtualFile subVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(sub);
    assertThat(subVf).isNotNull();
    try {
      AsciiDocWrapper wrapper = new AsciiDocWrapper(getProject(), subVf, null, "doc.adoc");
      assertThat(wrapper.convertTo(doc, "", Collections.emptyList(), AsciiDocWrapper.FileType.HTML)).isTrue();
      String html = Files.readString(new File(sub, "doc.html").toPath(), UTF_8);
      assertThat(html).contains("Hello from part").doesNotContain("Unresolved directive");
    } finally {
      FileUtil.delete(base);
    }
  }

  public void testShouldExportFreemarkerTemplateWithIncludeWithAttribute() throws Exception {
    File base = new File(System.getProperty("java.io.tmpdir"), "freemarker-attr-" + System.nanoTime());
    File sub = new File(base, "sub");
    assertThat(sub.mkdirs()).isTrue();
    Files.writeString(new File(base, "part.adoc").toPath(), "Hello from part\n", UTF_8);
    File doc = new File(sub, "doc.adoc");
    Files.writeString(doc.toPath(), "<#if a>\n</#if>\n= Doc\n:partsdir: ..\n\ninclude::{partsdir}/part.adoc[]\n", UTF_8);
    VirtualFile subVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(sub);
    assertThat(subVf).isNotNull();
    try {
      AsciiDocWrapper wrapper = new AsciiDocWrapper(getProject(), subVf, null, "doc.adoc");
      assertThat(wrapper.convertTo(doc, "", Collections.emptyList(), AsciiDocWrapper.FileType.HTML)).isTrue();
      String html = Files.readString(new File(sub, "doc.html").toPath(), UTF_8);
      assertThat(html).contains("Hello from part").doesNotContain("Unresolved directive").doesNotContain("&lt;#");
    } finally {
      FileUtil.delete(base);
    }
  }

  public void testShouldRenderPlainAsciidoc() {
    String html = asciidocWrapper.render("this is *bold*.", Collections.emptyList());
    assertThat(html).withFailMessage("should contain formatted output").contains("<strong>bold</strong>");
    assertThat(html).withFailMessage("should contain data line to allow navigation to source line in preview").contains("data-line-stdin-1");
  }

  // GitHub only renders Mermaid for [source,mermaid] and ```mermaid, so the built-in Mermaid support should handle them too (#1463)
  public void testShouldRenderMermaidSourceBlock() {
    String html = asciidocWrapper.render("""
      .A title
      [source,mermaid]
      ----
      graph TD
        A --> B
      ----

      [mermaid]
      ----
      graph LR
        C --> D
      ----

      [source,java]
      ----
      class E {}
      ----
      """, Collections.emptyList());
    assertThat(html).contains("<pre class=\"mermaid\">graph TD\n  A --> B</pre>");
    assertThat(html).contains("<pre class=\"mermaid\">graph LR\n  C --> D</pre>");
    assertThat(html).contains("A title");
    assertThat(html).contains("data-lang=\"java\"");
    assertThat(html).doesNotContain("language-mermaid");
  }

  public void testShouldRenderMermaidTheme() {
    String html = asciidocWrapper.render("""
      [mermaid,theme=forest]
      ----
      flowchart
        A --> B
      ----

      [mermaid,theme=dark]
      ----
      ---
      title: Example
      ---
      flowchart
        C --> D
      ----
      """, Collections.emptyList());
    assertThat(html).contains("<pre class=\"mermaid\">%%{init: {'theme': 'forest'}}%%\nflowchart\n  A --> B</pre>");
    assertThat(html).contains("<pre class=\"mermaid\">---\ntitle: Example\n---\n%%{init: {'theme': 'dark'}}%%\nflowchart\n  C --> D</pre>");
  }

  public void testShouldUseCustomStylesheet() throws IOException {
    File testCss = new File(System.getProperty("java.io.tmpdir"), "test.css");
    try (BufferedWriter writer = Files.newBufferedWriter(testCss.toPath(), UTF_8)) {
      writer.write("/* testcss */");
      writer.flush();
      String html = asciidocWrapper.render(":stylesheet: test.css", Collections.emptyList());
      html = "<head></head>" + html;
      html = AsciiDocWrapper.enrichPage(html, "/* standardcss */", null, null, null, asciidocWrapper.getAttributes(), getProject());
      assertThat(html).withFailMessage("should contain testcss").contains("testcss");
      assertThat(html).withFailMessage("should not contain standardcss").doesNotContain("standardcss");
    }
    if (!testCss.delete()) {
      throw new RuntimeException("unable to delete file");
    }
  }

  public void testShouldUseLinkedStylesheetAndDir() {
    String html = asciidocWrapper.render("""
      :linkcss:
      :stylesdir: https://example.com
      :stylesheet: dark.css""", Collections.emptyList());
    html = "<head></head>" + html;
    html = AsciiDocWrapper.enrichPage(html, "/* standardcss */", null, null, null, asciidocWrapper.getAttributes(), getProject());
    assertThat(html).withFailMessage("should contain testcss").containsPattern("<link[^>]*https://example.com/dark.css");
    assertThat(html).withFailMessage("should contain standardcss as backup").contains("standardcss");
  }

  public void testShouldUseLinkedStylesheetWithoutDir() {
    String html = asciidocWrapper.render(":linkcss:\n" +
      ":stylesheet: https://example.com/dark.css", Collections.emptyList());
    html = "<head></head>" + html;
    html = AsciiDocWrapper.enrichPage(html, "/* standardcss */", null, null, null, asciidocWrapper.getAttributes(), getProject());
    assertThat(html).withFailMessage("should contain testcss").containsPattern("<link[^>]*https://example.com/dark.css");
    assertThat(html).withFailMessage("should contain standardcss as backup").contains("standardcss");
  }

  public void testShouldUseDocInfoHeader() throws IOException {
    File docinfoHeader = new File(System.getProperty("java.io.tmpdir"), "docinfo.html");
    File docinfoFooter = new File(System.getProperty("java.io.tmpdir"), "docinfo-footer.html");
    try (BufferedWriter writerHeader = Files.newBufferedWriter(docinfoHeader.toPath(), UTF_8);
         BufferedWriter writerFooter = Files.newBufferedWriter(docinfoFooter.toPath(), UTF_8)) {
      writerHeader.write("<!-- myHeader -->");
      writerHeader.flush();
      writerFooter.write("<!-- myFooter -->");
      writerFooter.flush();
      String html = asciidocWrapper.render(":docinfo: shared", Collections.emptyList());
      html = "<head></head><body>" + html + "</body>";
      html = AsciiDocWrapper.enrichPage(html, "/* standardcss */", null, null, null, asciidocWrapper.getAttributes(), getProject());
      assertThat(html).contains("myHeader");
      assertThat(html).contains("myFooter");
    }
    if (!docinfoHeader.delete()) {
      throw new RuntimeException("unable to delete file");
    }
    if (!docinfoFooter.delete()) {
      throw new RuntimeException("unable to delete file");
    }
  }

  public void testShouldInjectCarouselsScriptWhenCarouselIsPresent() {
    String html = "<html><head></head><body>" +
      "<div id=\"content\"><div class=\"openblock carousel is-loading\">carousel</div></div>" +
      "</body></html>";
    String enriched = AsciiDocWrapper.enrichPage(html, null, null, null,
      "<script src=\"carousels.js\"></script>", new HashMap<>(), getProject());
    assertThat(enriched).contains("<script src=\"carousels.js\"></script></body>");
  }

  public void testShouldNotInjectCarouselsScriptWithoutCarousel() {
    String html = "<html><head></head><body><div id=\"content\">text</div></body></html>";
    String enriched = AsciiDocWrapper.enrichPage(html, null, null, null,
      "<script src=\"carousels.js\"></script>", new HashMap<>(), getProject());
    assertThat(enriched).doesNotContain("carousels.js");
  }

  // disabled due to classloader problems; plugin's Snake YAML is not used
  public void disabledTestShouldRenderPdf() throws IOException {
    // given...
    File asciidoc = File.createTempFile("asciidocforapdf", ".adoc");
    File pdf = new File(asciidoc.getAbsoluteFile().getAbsolutePath().replaceAll("\\.adoc$", ".pdf"));
    try {
      assertThat(pdf.getName()).withFailMessage("replacement should have worked").endsWith(".pdf");
      if (pdf.exists()) {
        fail("PDF already exists, but shouldn't before runnning AsciiDoc");
      }
      Writer fw = Files.newBufferedWriter(asciidoc.toPath(), UTF_8);
      fw.write("Hello world.");
      fw.close();

      // when...
      this.asciidocWrapper.convertTo(asciidoc, "", new ArrayList<>(), AsciiDocWrapper.FileType.PDF);

      // then...
      Assert.assertTrue(pdf.exists());

    } finally {
      // cleanup...
      if (asciidoc.exists()) {
        if (!asciidoc.delete()) {
          log.warn("unable to delete source file");
        }
      }
      if (pdf.exists()) {
        if (!pdf.delete()) {
          log.warn("unable to delete destination file");
        }
      }
    }
  }

  public void testShouldRenderHtml() throws IOException {
    // given...
    File asciidoc = File.createTempFile("asciidocforhtml", ".adoc");
    File html = new File(asciidoc.getAbsoluteFile().getAbsolutePath().replaceAll("\\.adoc$", ".html"));
    File diagram = new File(asciidoc.getAbsoluteFile().getAbsolutePath().replaceAll("asciidocforhtml.*adoc$", "uml-example.png"));
    try {
      assertThat(html.getName()).withFailMessage("replacement should have worked").endsWith(".html");
      assertThat(diagram.getName()).withFailMessage("replacement should have worked").endsWith(".png");
      if (html.exists()) {
        fail("HTML already exists, but shouldn't before running AsciiDoc");
      }
      if (diagram.exists()) {
        fail("Diagram already exists, but shouldn't before running AsciiDoc");
      }
      Writer fw = Files.newBufferedWriter(asciidoc.toPath(), UTF_8);
      fw.write("""
        Hello world.

        [plantuml, uml-example, png]
        ----
        @startuml
        Alice -> Bob: Authentication Request
        @enduml
        ----""");
      fw.close();

      // when...
      this.asciidocWrapper.convertTo(asciidoc, "", new ArrayList<>(), AsciiDocWrapper.FileType.HTML);

      // then...
      Assert.assertTrue(html.exists());
      Assert.assertTrue(diagram.exists());

    } finally {
      // cleanup...
      if (asciidoc.exists()) {
        if (!asciidoc.delete()) {
          log.warn("unable to delete source file");
        }
      }
      if (html.exists()) {
        if (!html.delete()) {
          log.warn("unable to delete destination file");
        }
      }
      if (diagram.exists()) {
        if (!diagram.delete()) {
          log.warn("unable to delete destination file");
        }
      }
    }
  }

  public void testShouldRenderAttributesAsciidoc() {
    String expectedContent = "should replace attribute placeholder with value";
    AsciiDocApplicationSettings.getInstance().getAsciiDocPreviewSettings().getAttributes().put("attr", expectedContent);
    String html = asciidocWrapper.render("{attr}", Collections.emptyList());
    assertThat(html).contains(expectedContent);
  }

  public void testShouldRenderBlockdiagWithSubstUsingKroki() {
    AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(new AsciiDocPreviewSettings(
      SplitFileEditor.SplitEditorLayout.SPLIT,
      AsciiDocJCEFHtmlPanelProvider.INFO,
      AsciiDocHtmlPanel.PreviewTheme.INTELLIJ,
      SafeMode.UNSAFE,
      new HashMap<>(),
      true,
      true,
      true,
      "",
      "",
      true,
      true,
      true,
      "",
      true,
      true,
      true,
      1,
      false,
      "",
      null));
    try {
      String html = asciidocWrapper.render("""
        :action: generates

        [blockdiag,block-diag,svg,subs=+attributes]
        ----
        blockdiag {
          Kroki -> {action} -> "Block diagrams";
          Kroki -> is -> "very easy!";
        }
        ----
        """, Collections.emptyList());
      assertThat(html).contains("https://kroki.io/blockdiag/svg/eNpLyslPzk7JTExXqOZSUPAuys_OVNC1U0hPzUstSixJLQZxlJxAihRAqooSc4uVrJFVZkKUlKUWVSqkJhZXKgKlawGuixqn");
    } finally {
      AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(AsciiDocPreviewSettings.DEFAULT);
    }
  }

  // The embedded Kroki extension (asciidoctor-kroki 2.0) resolves PlantUML !include directives relative to the
  // diagram file before the diagram is sent: the Kroki server has no file system, so without this the include
  // line would be dropped there and the diagram rendered without it. Verified by decoding the diagram text from
  // the generated Kroki URL.
  public void testShouldInlineRelativePlantUmlIncludesUsingKroki() throws Exception {
    File dir = new File(System.getProperty("java.io.tmpdir"), "krokiIncludes-" + System.nanoTime());
    assertThat(dir.mkdirs()).isTrue();
    AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(new AsciiDocPreviewSettings(
      SplitFileEditor.SplitEditorLayout.SPLIT, AsciiDocJCEFHtmlPanelProvider.INFO, AsciiDocHtmlPanel.PreviewTheme.INTELLIJ,
      SafeMode.UNSAFE, new HashMap<>(), true, true, true, "", "", true, true, true, "", true, true, true, 1, false, "", null));
    try {
      Files.writeString(new File(dir, "layout.puml").toPath(), "@startuml\nskinparam backgroundColor LayoutMarker\n@enduml\n", UTF_8);
      Files.writeString(new File(dir, "model.puml").toPath(), "@startuml\n!include layout.puml\nclass ModelMarker\n@enduml\n", UTF_8);
      String html = asciidocWrapper.render("plantuml::" + new File(dir, "model.puml").getPath().replace('\\', '/') + "[]\n", Collections.emptyList());
      Matcher m = Pattern.compile("https://kroki.io/plantuml/(?:svg|png)/([A-Za-z0-9_-]+)").matcher(html);
      assertThat(m.find()).withFailMessage("expected a Kroki PlantUML URL: %s", html).isTrue();
      byte[] deflated = Base64.getUrlDecoder().decode(m.group(1));
      Inflater inflater = new Inflater();
      inflater.setInput(deflated);
      byte[] buffer = new byte[8192];
      String diagram = new String(buffer, 0, inflater.inflate(buffer), UTF_8);
      assertThat(diagram)
        .withFailMessage("expected the relative include to be inlined before sending to Kroki: %s", diagram)
        .contains("ModelMarker")
        .contains("LayoutMarker")
        .doesNotContain("!include");
    } finally {
      AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(AsciiDocPreviewSettings.DEFAULT);
      com.intellij.openapi.util.io.FileUtil.delete(dir);
    }
  }

  // The Kroki server provides the C4-PlantUML files itself, so such an include must not turn into a placeholder.
  public void testShouldNotShowPlaceholderForC4IncludesUsingKroki() throws Exception {
    AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(krokiEnabledSettings());
    try {
      String html = asciidocWrapper.render("[plantuml]\n----\n@startuml\n!include C4_Container.puml\nContainer(a, \"A\")\n@enduml\n----\n", Collections.emptyList());
      assertThat(html)
        .withFailMessage("expected a Kroki image for the C4 include: %s", html)
        .contains("https://kroki.io/plantuml/")
        .doesNotContain("kroki-placeholder");
      html = asciidocWrapper.render("[plantuml]\n----\n@startuml\n!include missing-style.puml\n@enduml\n----\n", Collections.emptyList());
      assertThat(html)
        .withFailMessage("expected a placeholder for the missing include: %s", html)
        .contains("kroki-placeholder");
    } finally {
      AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(AsciiDocPreviewSettings.DEFAULT);
    }
  }

  // An inline [plantuml] block has no file location; its includes resolve via kroki-plantuml-include-paths, which
  // a document can point at a directory relative to itself with {docdir}.
  public void testShouldInlinePlantUmlIncludesFromIncludePathsUsingKroki() throws Exception {
    File dir = new File(System.getProperty("java.io.tmpdir"), "krokiIncludePaths-" + System.nanoTime());
    File lib = new File(dir, "lib");
    assertThat(lib.mkdirs()).isTrue();
    AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(new AsciiDocPreviewSettings(
      SplitFileEditor.SplitEditorLayout.SPLIT, AsciiDocJCEFHtmlPanelProvider.INFO, AsciiDocHtmlPanel.PreviewTheme.INTELLIJ,
      SafeMode.UNSAFE, new HashMap<>(), true, true, true, "", "", true, true, true, "", true, true, true, 1, false, "", null));
    try {
      Files.writeString(new File(lib, "colors.puml").toPath(), "@startuml\nskinparam backgroundColor PathsMarker\n@enduml\n", UTF_8);
      AsciiDocWrapper wrapper = new AsciiDocWrapper(getProject(), LocalFileSystem.getInstance().refreshAndFindFileByIoFile(dir), null, "test");
      String html = wrapper.render(":kroki-plantuml-include-paths: {docdir}/lib\n\n[plantuml]\n----\n@startuml\n!include colors.puml\nclass BlockMarker\n@enduml\n----\n", Collections.emptyList());
      Matcher m = Pattern.compile("https://kroki.io/plantuml/(?:svg|png)/([A-Za-z0-9_-]+)").matcher(html);
      assertThat(m.find()).withFailMessage("expected a Kroki PlantUML URL: %s", html).isTrue();
      Inflater inflater = new Inflater();
      inflater.setInput(Base64.getUrlDecoder().decode(m.group(1)));
      byte[] buffer = new byte[8192];
      String diagram = new String(buffer, 0, inflater.inflate(buffer), UTF_8);
      assertThat(diagram)
        .withFailMessage("expected the include to be resolved via kroki-plantuml-include-paths: %s", diagram)
        .contains("BlockMarker")
        .contains("PathsMarker")
        .doesNotContain("!include");
    } finally {
      AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(AsciiDocPreviewSettings.DEFAULT);
      com.intellij.openapi.util.io.FileUtil.delete(dir);
    }
  }

  public void testShouldRenderErdUsingKroki() {
    AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(new AsciiDocPreviewSettings(
      SplitFileEditor.SplitEditorLayout.SPLIT,
      AsciiDocJCEFHtmlPanelProvider.INFO,
      AsciiDocHtmlPanel.PreviewTheme.INTELLIJ,
      SafeMode.UNSAFE,
      new HashMap<>(),
      true,
      true,
      true,
      "",
      "",
      true,
      true,
      true,
      "",
      true,
      true,
      true,
      1,
      false,
      "",
      null));
    try {
      String html = asciidocWrapper.render("""
        [erd]
        ----
        [Person]
        *name
        height
        weight
        +birth_location_id

        [Location]
        *id
        city
        state
        country

        Person *--1 Location
        ----
        """, Collections.emptyList());
      // on Mac ARM, the JavaFX provider is not available, therefore it won't switch to PNG by default
      assertThat(html).containsPattern("https://kroki.io/erd/(svg|png)/eNqLDkgtKs7Pi" +
        "-XSykvMTeXKSM1MzyjhKodQ2kmZRSUZ8Tn5yYklmfl58ZkpXFzRPlAeUAuQn5xZUslVXJJYksqVnF-aV1JUycUFMVJBS1fXUAGmGgCFAiQX");
    } finally {
      AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(AsciiDocPreviewSettings.DEFAULT);
    }
  }

  public void testShouldRenderNomnomlUsingALocalKroki() {
    AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(new AsciiDocPreviewSettings(
      SplitFileEditor.SplitEditorLayout.SPLIT,
      AsciiDocJCEFHtmlPanelProvider.INFO,
      AsciiDocHtmlPanel.PreviewTheme.INTELLIJ,
      SafeMode.UNSAFE,
      new HashMap<>(),
      true,
      true,
      true,
      "",
      "",
      true,
      true,
      true,
      "http://internal.secure.domain/kroki",
      true,
      true,
      true,
      1,
      false,
      "",
      null));
    try {
      String html = asciidocWrapper.render("""
        [nomnoml]
        ----
        [Pirate|eyeCount: Int|raid();pillage()|
          [beard]--[parrot]
          [beard]-:>[foul mouth]
        ]
        ----
        """, Collections.emptyList());
      assertThat(html).contains("http://internal.secure.domain/kroki/nomnoml/svg/eNqLDsgsSixJrUmtTHXOL80rsVLwzCupKUrMTNHQtC7IzMlJTE_V0KzhUlCITkpNLEqJ1dWNLkgsKsoviUUSs7KLTssvzVHIzS8tyYjligUAMhEd0g==");
    } finally {
      AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(AsciiDocPreviewSettings.DEFAULT);
    }
  }

  public void testShouldRenderWaveDrom() {
    AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(new AsciiDocPreviewSettings(
      SplitFileEditor.SplitEditorLayout.SPLIT,
      AsciiDocJCEFHtmlPanelProvider.INFO,
      AsciiDocHtmlPanel.PreviewTheme.INTELLIJ,
      SafeMode.UNSAFE,
      new HashMap<>(),
      true,
      true,
      true,
      "",
      "",
      true,
      true,
      true,
      "",
      true,
      true,
      true,
      1,
      false,
      "",
      null));
    try {
      String html = asciidocWrapper.render("""
        [wavedrom]
        ....
        { signal: [
          { name: "clk",         wave: "p.....|..." },
          { name: "Data",        wave: "x.345x|=.x", data: ["head", "body", "tail", "data"] },
          { name: "Request",     wave: "0.1..0|1.0" },
          {},
          { name: "Acknowledge", wave: "1.....|01." }
        ]}
        ....
        """, Collections.emptyList());
      assertThat(html).contains("https://kroki.io/wavedrom/svg/eNqrVijOTM9LzLFSiOZSUKhWyEvMTbVSUErOyVbSUYCB8sQykGCBHgjUALGSQq0OsnKXxJJEhHqo8go9YxPTihpbvQqgVApQBdAOpYzUxBQgVykpP6USRJckZuaAaJC8UiyasUGphaWpxSVQk6HGGugZ6ukZ1BjqGcBcgarJMTk7L788JzUlPRWoEarJEOJ0A0OQ07liawGPW0Gr");
    } finally {
      AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(AsciiDocPreviewSettings.DEFAULT);
    }
  }

  public void testShouldRenderVega() {
    AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(new AsciiDocPreviewSettings(
      SplitFileEditor.SplitEditorLayout.SPLIT,
      AsciiDocJCEFHtmlPanelProvider.INFO,
      AsciiDocHtmlPanel.PreviewTheme.INTELLIJ,
      SafeMode.UNSAFE,
      new HashMap<>(),
      true,
      true,
      true,
      "",
      "",
      true,
      true,
      true,
      "",
      true,
      true,
      true,
      1,
      false,
      "",
      null));
    try {
      String html = asciidocWrapper.render("""
        [vega]
        ....
        {
          "$schema": "https://vega.github.io/schema/vega/v5.json",
          "width": 400,
          "height": 200,
          "padding": 5,

          "data": [
            {
              "name": "table",
              "values": [
                {"category": "A", "amount": 28},
                {"category": "B", "amount": 55},
                {"category": "C", "amount": 43},
                {"category": "D", "amount": 91},
                {"category": "E", "amount": 81},
                {"category": "F", "amount": 53},
                {"category": "G", "amount": 19},
                {"category": "H", "amount": 87}
              ]
            }
          ],

          "signals": [
            {
              "name": "tooltip",
              "value": {},
              "on": [
                {"events": "rect:mouseover", "update": "datum"},
                {"events": "rect:mouseout",  "update": "{}"}
              ]
            }
          ],

          "scales": [
            {
              "name": "xscale",
              "type": "band",
              "domain": {"data": "table", "field": "category"},
              "range": "width",
              "padding": 0.05,
              "round": true
            },
            {
              "name": "yscale",
              "domain": {"data": "table", "field": "amount"},
              "nice": true,
              "range": "height"
            }
          ],

          "axes": [
            { "orient": "bottom", "scale": "xscale" },
            { "orient": "left", "scale": "yscale" }
          ],

          "marks": [
            {
              "type": "rect",
              "from": {"data":"table"},
              "encode": {
                "enter": {
                  "x": {"scale": "xscale", "field": "category"},
                  "width": {"scale": "xscale", "band": 1},
                  "y": {"scale": "yscale", "field": "amount"},
                  "y2": {"scale": "yscale", "value": 0}
                },
                "update": {
                  "fill": {"value": "steelblue"}
                },
                "hover": {
                  "fill": {"value": "red"}
                }
              }
            },
            {
              "type": "text",
              "encode": {
                "enter": {
                  "align": {"value": "center"},
                  "baseline": {"value": "bottom"},
                  "fill": {"value": "#333"}
                },
                "update": {
                  "x": {"scale": "xscale", "signal": "tooltip.category", "band": 0.5},
                  "y": {"scale": "yscale", "signal": "tooltip.amount", "offset": -2},
                  "text": {"signal": "tooltip.amount"},
                  "fillOpacity": [
                    {"test": "datum === tooltip", "value": 0},
                    {"value": 1}
                  ]
                }
              }
            }
          ]
        }
        ....
        """, Collections.emptyList());
      // on Mac ARM, the JavaFX provider is not available, therefore it won't switch to PNG by default
      assertThat(html).containsPattern("https://kroki" +
        ".io/vega/(svg|png)" +
        "/eNqVVcmSmzAQvfsrKCVHgrE9VGZc5UP23PIBKR8ENKAZgSgQjikX_x5JLELYcpzLMDTv9fq6fVk5DnpfRxnkGO0dlHFe1vv1-gQp9lLCsyb0CFv3AGVdnwLvtWYFciX1D4l5JohPvq_eMyBpxoVhOxhKHMekSIUlcFfSEGMuI_0W_zvORf0V1gLnIONzHFJQrpX5hGkD9QRXFBRhDimrWon_hFwH4Zw1hQr63LkW4GcDGARW4BcD-LSzAr8awJeNFfjNAD7bgd_NHO2hfxjAzYsV-NMM_bEbcEf1lG_Hfio1SQtM6zuDYYxyUi5GI75cpuBIiMKcFJyg4NIpqiDie5FHDewElcyqKYUSlGvxbHJk1HCT2HDBmxMvHbIXFGEKd-o5K4Auh7elsoe4iLU1ZjkmsqrLqNtRoQ5KCNBYWqaG605UuEiVu34_JrveBt_zAw0XA5KueNVAX4h7O-t2kfVD-Q3z19kVJIIh2nXGwwYv-4nP826KWVcElKhQyDhnuYzYJ6ebO5Uxh1NIuAFuR7AOluPq7cbsxhlJTegeJJWIrjswNEBXC0XEYqXUSWDCxoUK5yZhPCsvyyLuT1oRxyN4k6wEJZbUpLQmvL2OtZxaT9vaeOM6-t2En1H10hgVJ4RS5XBko5oD0FC-3PaTqfX9p5sK4rmD1fy51PY4VQ7n2VQfnhqm4nSZ0aMeaLYuxDVQUoAJHcRrQq_rebfb7dD_dNaqpf7Qzi6qN4lKi8X3ggflcu1u0I34xpKkBrlzH7amN9Vp5dDGvu7HrxJHhLfGge9vNYeaT2fcORwOzvRbMZelu6CNXzbd7MPRphl5G1bdX_2bNmU=");
    } finally {
      AsciiDocApplicationSettings.getInstance().setAsciiDocPreviewSettings(AsciiDocPreviewSettings.DEFAULT);
    }
  }

  private String highlightJsCss(String highlightJsDir, String docFile) {
    Map<String, String> attributes = new HashMap<>();
    attributes.put("source-highlighter", "highlightjs");
    attributes.put("highlightjsdir", highlightJsDir);
    attributes.put("docfile", docFile);
    return AsciiDocWrapper.enrichPageHighlightJs("<head></head><body></body>", attributes, getProject());
  }

  public void testHighlightJsDirWithFileUrlInsideProjectIsServed() {
    String html = highlightJsCss("file:///src/hl", "/src/doc.adoc");
    assertThat(html).contains("file=%2Fsrc%2Fhl%2Fstyles%2Fgithub.min.css");
  }

  public void testHighlightJsDirRelativeInsideProjectIsServed() {
    String html = highlightJsCss("hl", "/src/doc.adoc");
    // must be a plain path, not the URL of the virtual file (like "file:///src/hl")
    assertThat(html).contains("file=%2Fsrc%2Fhl%2Fstyles%2Fgithub.min.css");
  }

  public void testHighlightJsDirOutsideProjectIsNotServed() {
    // a "file:" URL or relative path that doesn't lead to a project root must not be signed as-is
    String html = highlightJsCss("file:///elsewhere/hl", "/src/doc.adoc");
    assertThat(html).doesNotContain("elsewhere");
    html = highlightJsCss("hl", "/elsewhere/doc.adoc");
    assertThat(html).doesNotContain("hl%2Fstyles");
  }

}
