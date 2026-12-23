package org.asciidoc.intellij.psi;

import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.grazie.text.TextContent;
import com.intellij.grazie.text.TextExtractor;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiPolyVariantReference;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiWhiteSpace;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.spellchecker.inspections.Splitter;
import com.intellij.spellchecker.tokenizer.TokenConsumer;
import com.intellij.spellchecker.tokenizer.Tokenizer;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.asciidoc.intellij.AsciiDocExtensionService;
import org.asciidoc.intellij.AsciiDocSpellcheckingStrategy;
import org.asciidoc.intellij.file.AsciiDocFileType;
import org.asciidoc.intellij.grazie.AsciiDocGrazieTextExtractor;
import org.asciidoc.intellij.parser.AsciiDocElementTypes;
import org.assertj.core.api.Assertions;
import org.intellij.lang.annotations.Language;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.yaml.psi.YAMLSequence;
import org.jetbrains.yaml.psi.impl.YAMLBlockMappingImpl;
import org.jetbrains.yaml.psi.impl.YAMLQuotedTextImpl;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Tests for {@link org.asciidoc.intellij.parser.AsciiDocParserImpl}.
 * HINT: instead of this test, consider a known good test in {@link AsciiDocParserTest}
 *
 * @author yole
 */
@SuppressWarnings({"AsciiDocLinkResolve", "AsciiDocHeadingStyle", "AsciiDocAttributeShouldBeDefined"})
public class AsciiDocPsiTest extends BasePlatformTestCase {

  public void testImageBlockMacro() {
    PsiFile psiFile = configureByAsciiDoc("image::foo.png[Foo]");
    AsciiDocBlockMacro blockMacro = (AsciiDocBlockMacro) psiFile.getChildren()[0];
    assertEquals("image", blockMacro.getMacroName());
    PsiReference[] references = blockMacro.getReferences();
    assertEquals(1, references.length);
  }

  public void testVideoBlockMacroLocal() {
    PsiFile psiFile = configureByAsciiDoc("video::foo.mp4[]");
    AsciiDocBlockMacro blockMacro = (AsciiDocBlockMacro) psiFile.getChildren()[0];
    assertEquals("video", blockMacro.getMacroName());
    PsiReference[] references = blockMacro.getReferences();
    assertEquals(1, references.length);
  }

  public void testVideoBlockMacroRemotePlain() {
    PsiFile psiFile = configureByAsciiDoc("video::foo.mp4[youtube]");
    AsciiDocBlockMacro blockMacro = (AsciiDocBlockMacro) psiFile.getChildren()[0];
    assertEquals("video", blockMacro.getMacroName());
    PsiReference[] references = blockMacro.getReferences();
    assertEquals(0, references.length);
  }

  public void testVideoBlockMacroRemoteAttribute() {
    PsiFile psiFile = configureByAsciiDoc("video::foo.mp4[poster=vimeo]");
    AsciiDocBlockMacro blockMacro = (AsciiDocBlockMacro) psiFile.getChildren()[0];
    assertEquals("video", blockMacro.getMacroName());
    PsiReference[] references = blockMacro.getReferences();
    assertEquals(0, references.length);
  }

  public void testBlockId() {
    PsiFile psiFile = configureByAsciiDoc("[#id]");
    AsciiDocBlockId blockMacro = PsiTreeUtil.findChildOfType(psiFile, AsciiDocBlockId.class);
    assertNotNull(blockMacro);
    assertEquals(blockMacro.getName(), "id");
  }

  public void testAnchorMacroDefinesBlockId() {
    PsiFile file = configureByAsciiDoc("Text anchor:target[Reference text] continues.\n\nxref:target[]\n");
    AsciiDocBlockId id = PsiTreeUtil.findChildOfType(file, AsciiDocBlockId.class);
    assertNotNull(id);
    assertEquals("target", id.getName());
    AsciiDocLink link = PsiTreeUtil.findChildOfType(file, AsciiDocLink.class);
    assertNotNull(link);
    assertEquals(id, link.getReferences()[0].resolve());
    WriteCommandAction.runWriteCommandAction(getProject(), () -> {
      id.setName("renamed");
    });
    assertTrue(file.getText().contains("anchor:renamed[Reference text]"));
  }

  public void testBlockIdWithAttributeReference() {
    PsiFile psiFile = configureByAsciiDoc("[#id{attr}]");
    AsciiDocBlockId blockMacro = PsiTreeUtil.findChildOfType(psiFile, AsciiDocBlockId.class);
    assertNotNull(blockMacro);
    assertEquals(blockMacro.getName(), "id{attr}");
  }

  public void testBlockIdInBlockAttributesWithAttributeReference() {
    PsiFile psiFile = configureByAsciiDoc("[id=\"id{attr}\"]");
    AsciiDocBlockId blockMacro = PsiTreeUtil.findChildOfType(psiFile, AsciiDocBlockId.class);
    assertNotNull(blockMacro);
    assertEquals(blockMacro.getName(), "id{attr}");
    AsciiDocBlockId newElement = WriteCommandAction.runWriteCommandAction(myFixture.getProject(),
      (Computable<AsciiDocBlockId>) () -> (AsciiDocBlockId) blockMacro.setName("newid{newattr}"));
    assertEquals(newElement.getName(), "newid{newattr}");
  }

  public void testExampleBlock() {
    PsiFile psiFile = configureByAsciiDoc("====\nfoo\n====\n");
    PsiElement[] children = psiFile.getChildren();
    assertEquals(2, children.length);
    assertInstanceOf(children[0], AsciiDocStandardBlock.class);
  }

  public void testExampleBlockWithTitle() {
    PsiFile psiFile = configureByAsciiDoc(".Xyzzy\n====\nfoo\n====\n");
    PsiElement[] children = psiFile.getChildren();
    assertEquals(2, children.length);
    AsciiDocStandardBlock block = (AsciiDocStandardBlock) children[0];
    assertEquals("Xyzzy", block.getTitle());
  }

  public void testImageBlockMacroWithTitle() {
    PsiFile psiFile = configureByAsciiDoc(".Xyzzy\nimage::foo.png[]");
    PsiElement[] children = psiFile.getChildren();
    assertEquals(1, children.length);
    AsciiDocBlockMacro blockMacro = (AsciiDocBlockMacro) children[0];
    assertEquals("image", blockMacro.getMacroName());
    assertEquals("Xyzzy", blockMacro.getTitle());
  }

  public void testImageBlockMacroWithReferences() {
    PsiFile psiFile = configureByAsciiDoc("image::dir/foo.png[]");
    PsiElement[] children = psiFile.getChildren();
    assertEquals(1, children.length);
    AsciiDocBlockMacro blockMacro = (AsciiDocBlockMacro) children[0];
    assertEquals(2, blockMacro.getReferences().length);
    assertEquals(AsciiDocFileReference.class, blockMacro.getReferences()[0].getClass());
    // parent folder should be visible
    assertEquals(3, blockMacro.getReferences()[0].getVariants().length);
    assertTrue(((LookupElementBuilder) blockMacro.getReferences()[0].getVariants()[0]).getAllLookupStrings().contains(".."));
  }

  public void testFileNamesWithLineSeparatorsAreNotOfferedAsVariants() {
    // macOS folders can contain a file named "Icon\r"
    myFixture.addFileToProject("dir/Icon\r", "");
    myFixture.addFileToProject("dir/other.png", "");
    PsiFile psiFile = configureByAsciiDoc("image::dir/foo.png[]");
    AsciiDocBlockMacro blockMacro = (AsciiDocBlockMacro) psiFile.getChildren()[0];
    List<String> items = new ArrayList<>();
    for (Object variant : blockMacro.getReferences()[1].getVariants()) {
      items.add(((LookupElementBuilder) variant).getLookupString());
    }
    assertContainsElements(items, "other.png");
    assertDoesntContain(items, "Icon\r");
  }

  public void testIfdefBlockMacroWithReferences() {
    PsiFile psiFile = configureByAsciiDoc(":hi: ho\nifdef::hi,ho+hu[]");
    PsiElement[] children = psiFile.getChildren();
    assertEquals(3, children.length);
    AsciiDocBlockMacro blockMacro = (AsciiDocBlockMacro) children[2];
    assertEquals(3, blockMacro.getChildren().length);
    AsciiDocAttributeReference ref = (AsciiDocAttributeReference) blockMacro.getChildren()[0];
    assertEquals(AsciiDocAttributeDeclarationReference.class, ref.getReferences()[0].getClass());
    Assertions.assertThat(ref.getReferences()[0].getVariants().length).isGreaterThan(1);
    Assertions.assertThat(((LookupElementBuilder) ref.getReferences()[0].getVariants()[0]).getLookupString()).isEqualTo("hi");
  }

  public void testIncompleteBlockMacroWithAttributesInNewLine() {
    PsiFile psiFile = configureByAsciiDoc("image::foo.png\n[hi]");
    PsiElement[] children = psiFile.getChildren();
    assertEquals(3, children.length);
    assertEquals("image::foo.png", children[0].getText());
    assertEquals("\n", children[1].getText());
    assertEquals("[hi]", children[2].getText());
  }

  public void testNestedLists() {
    PsiFile psiFile = configureByAsciiDoc("""
      . first
      .. test
      . second
      .. test""");
    PsiElement[] children = psiFile.getChildren();
    assertEquals(1, children.length);

    assertEquals(AsciiDocElementTypes.LIST, children[0].getNode().getElementType());

    assertEquals(2, children[0].getChildren().length);

    assertEquals(AsciiDocElementTypes.LIST_ITEM, children[0].getChildren()[0].getNode().getElementType());
    assertEquals(1, children[0].getChildren()[0].getChildren().length);

    assertEquals(AsciiDocElementTypes.LIST, children[0].getChildren()[0].getChildren()[0].getNode().getElementType());
    assertEquals(".. test", children[0].getChildren()[0].getChildren()[0].getText());

    assertEquals(AsciiDocElementTypes.LIST_ITEM, children[0].getChildren()[0].getNode().getElementType());
    assertEquals(1, children[0].getChildren()[1].getChildren().length);

  }


  public void testEnumerationFollowedByText() {
    PsiFile psiFile = configureByAsciiDoc("[square]\n* Hi\n\n* Ho\n* http://www.gmx.net\n\nText");
    PsiElement[] children = psiFile.getChildren();
    assertEquals(4, children.length);

    assertEquals(AsciiDocElementTypes.LIST, children[0].getNode().getElementType());

    assertEquals("\n", children[1].getText());

    assertEquals("\n", children[2].getText());

    assertEquals("Text", children[3].getText());
    assertEquals(AsciiDocElementTypes.BLOCK, children[3].getNode().getElementType());
  }

  public void testBlockAttributes() {
    PsiFile psiFile = configureByAsciiDoc("[NOTE]\n====\nfoo\n====\n");
    PsiElement[] children = psiFile.getChildren();
    assertEquals(2, children.length);
    AsciiDocStandardBlock block = (AsciiDocStandardBlock) children[0];
    assertEquals("NOTE", block.getStyle());
  }

  public void testBlockMacroWithAttributes() {
    PsiFile psiFile = configureByAsciiDoc("foo::bar[foo='bar',foo=\"bar\",foo=bar,{foo}={bar}]");
    PsiElement[] children = psiFile.getChildren();
    assertEquals(1, children.length);
  }

  public void testOldStyleHeader() {
    PsiFile psiFile = configureByAsciiDoc("H\n+\n");
    PsiElement[] children = psiFile.getChildren();
    assertEquals(2, children.length);
    AsciiDocSection section = (AsciiDocSection) children[0];
    assertEquals("H", section.getName());
  }

  public void testBlockFollowedBySomethingLookingLikeAHeaderButActuallyPlainText() {
    PsiFile psiFile = configureByAsciiDoc("====\n\n==== Test\n");
    PsiElement[] children = psiFile.getChildren();
    assertEquals(2, children.length);
    AsciiDocStandardBlock block = (AsciiDocStandardBlock) children[0];
    assertEquals("====\n\n==== Test", block.getText());
  }

  public void testSidebarBlockWithTitle() {
    PsiFile psiFile = configureByAsciiDoc(".Xyzzy\n****\nfoo\n****\n");
    PsiElement[] children = psiFile.getChildren();
    assertEquals(2, children.length);
    AsciiDocStandardBlock block = (AsciiDocStandardBlock) children[0];
    assertEquals("Xyzzy", block.getTitle());
  }

  public void testListingBlockAttributesThenSidebar() {
    PsiFile psiFile = configureByAsciiDoc("[source]\n----\nfoo\n----\n<1> Bar\n\n.Title\n****\nFoo\n****\n");
    AsciiDocBlock[] blocks = PsiTreeUtil.getChildrenOfType(psiFile, AsciiDocBlock.class);
    assertNotNull(blocks);
    assertEquals(3, blocks.length);
  }

  public void testListingWithBlankAfterDelimiter() {
    PsiFile psiFile = configureByAsciiDoc("[source]\n---- \nfoo\n----\nText");
    AsciiDocListing listing = PsiTreeUtil.getChildOfType(psiFile, AsciiDocListing.class);
    assertNotNull(listing);
    assertTrue(psiFile.getChildren()[1] instanceof PsiWhiteSpace);
    assertSame(psiFile.getChildren()[2].getNode().getElementType(), AsciiDocElementTypes.BLOCK);
  }

  public void testListingLanguage() {
    PsiFile psiFile = configureByAsciiDoc("[source,java]\n----\nfoo\n----\n");
    AsciiDocListing listing = PsiTreeUtil.getChildOfType(psiFile, AsciiDocListing.class);
    assertNotNull(listing);
    assertEquals("source-java", listing.getFenceLanguage());
  }

  public void testListingLanguageAcrossAttributeLines() {
    assertListingLanguage("[source,json]\n[caption=Example]", "source-json");
    assertListingLanguage("[caption=Example]\n[source,json]", "source-json");
    assertListingLanguage("[source,json]\n.Title\n[[example]]\n[caption=Example]", "source-json");
    assertListingLanguage("[source,json]\n[role=example,python]", "source-python");
    assertListingLanguage("[source,json]\n[.example,python]", "source-python");
    assertListingLanguage("[source]\n[language=json]", "source-json");
    assertListingLanguage("[source,json]\n[language=python]", "source-json");
    assertListingLanguage("[source,language=json]\n[language=python]", "source-python");
    assertListingLanguage("[source,json]\n[caption=Example,]", null);
    assertListingLanguage("[source,json]\n[example]", null);
  }

  private void assertListingLanguage(String attributes, String language) {
    PsiFile file = configureByAsciiDoc(attributes + "\n----\n{}\n----\n");
    AsciiDocListing listing = PsiTreeUtil.getChildOfType(file, AsciiDocListing.class);
    assertNotNull(attributes, listing);
    assertEquals(attributes, language, listing.getFenceLanguage());
  }

  public void testListingValidationOptionOnLaterAttributeLine() {
    for (String option : new String[]{"opts=novalidate", "%novalidate", "opts=other"}) {
      PsiFile file = configureByAsciiDoc("[source,json]\n[" + option + "]\n--\n{}\n--\n");
      AsciiDocListing listing = PsiTreeUtil.getChildOfType(file, AsciiDocListing.class);
      assertNotNull(option, listing);
      assertEquals(option, "opts=other".equals(option), listing.validateContent());
    }
  }

  public void testListingLanguageWithoutSource() {
    PsiFile psiFile = configureByAsciiDoc("[,java]\n----\nfoo\n----\n");
    AsciiDocListing listing = PsiTreeUtil.getChildOfType(psiFile, AsciiDocListing.class);
    assertNotNull(listing);
    assertEquals("source-java", listing.getFenceLanguage());
  }

  public void testDiagramLanguage() {
    PsiFile psiFile = configureByAsciiDoc("[plantuml]\n----\nfoo\n----\n");
    AsciiDocListing listing = PsiTreeUtil.getChildOfType(psiFile, AsciiDocListing.class);
    assertNotNull(listing);
    assertEquals("diagram-plantuml", listing.getFenceLanguage());
  }

  public void testDescriptionImagePlain() {
    PsiFile psiFile = configureByAsciiDoc("image::test.png[]");
    AsciiDocBlockMacro macro = PsiTreeUtil.getChildOfType(psiFile, AsciiDocBlockMacro.class);
    assertNotNull(macro);
    assertNull(macro.getTitle());
    assertEquals("image::test.png[]", macro.getFoldedSummary());
  }

  public void testDescriptionNestedNote() {
    PsiFile psiFile = configureByAsciiDoc("""
      [#id]
      Test:: Value
      +
      [NOTE]
      ====
      Note
      ====
      """);
    AsciiDocDescriptionItem descriptionItem = PsiTreeUtil.getChildOfType(PsiTreeUtil.getChildOfType(psiFile, AsciiDocList.class), AsciiDocDescriptionItem.class);
    assertNotNull(descriptionItem);
    assertEquals("Test: Value", descriptionItem.getFoldedSummary());
    AsciiDocBlock block = PsiTreeUtil.getChildOfType(descriptionItem, AsciiDocBlock.class);
    assertNotNull(block);
    assertEquals("[NOTE] Note", block.getFoldedSummary());
  }

  public void testDescriptionImageWithTitle() {
    PsiFile psiFile = configureByAsciiDoc(".Title\nimage::test.adoc[]");
    AsciiDocBlockMacro macro = PsiTreeUtil.getChildOfType(psiFile, AsciiDocBlockMacro.class);
    assertNotNull(macro);
    assertEquals("Title", macro.getTitle());
    assertEquals("Title", macro.getFoldedSummary());
  }

  public void testDescriptionListingPlain() {
    PsiFile psiFile = configureByAsciiDoc("----\nListing\n----\n");
    AsciiDocListing listing = PsiTreeUtil.getChildOfType(psiFile, AsciiDocListing.class);
    assertNotNull(listing);
    assertNull(listing.getTitle());
    assertEquals("Listing", listing.getDefaultTitle());
    assertEquals("----", listing.getFoldedSummary());
  }

  public void testDescriptionListingWithAttribute() {
    PsiFile psiFile = configureByAsciiDoc("[source]\n----\nListing\n----\n");
    AsciiDocListing listing = PsiTreeUtil.getChildOfType(psiFile, AsciiDocListing.class);
    assertNotNull(listing);
    assertNull(listing.getTitle());
    assertEquals("Listing", listing.getDefaultTitle());
    assertEquals("[source]", listing.getFoldedSummary());
  }

  public void testDescriptionListingWithAttributeAndTitle() {
    PsiFile psiFile = configureByAsciiDoc(".Title\n[source]\n----\nListing\n----\n");
    AsciiDocListing listing = PsiTreeUtil.getChildOfType(psiFile, AsciiDocListing.class);
    assertNotNull(listing);
    assertEquals("Title", listing.getTitle());
    assertEquals(".Title", listing.getFoldedSummary());
  }

  public void testDescriptionListingWithTitle() {
    PsiFile psiFile = configureByAsciiDoc(".Title\n----\nListing\n----\n");
    AsciiDocListing listing = PsiTreeUtil.getChildOfType(psiFile, AsciiDocListing.class);
    assertNotNull(listing);
    assertEquals("Title", listing.getTitle());
    assertEquals(".Title", listing.getFoldedSummary());
  }

  public void testDescriptionSection() {
    PsiFile psiFile = configureByAsciiDoc("== Section Title");
    AsciiDocSectionImpl section = PsiTreeUtil.getChildOfType(psiFile, AsciiDocSectionImpl.class);
    assertNotNull(section);
    assertEquals("Section Title", section.getTitle());
    assertEquals("== Section Title", section.getFoldedSummary());
  }

  public void testDescriptionSectionWithId() {
    PsiFile psiFile = configureByAsciiDoc("[[id]]\n== Section Title");
    AsciiDocSectionImpl section = PsiTreeUtil.getChildOfType(psiFile, AsciiDocSectionImpl.class);
    assertNotNull(section);
    assertEquals("Section Title", section.getTitle());
    assertEquals("== Section Title", section.getFoldedSummary());
    assertNotNull(section.getBlockId());
  }

  public void testDescriptionSectionWithIdAtEndOfLine() {
    PsiFile psiFile = configureByAsciiDoc("== Section Title [[id]]");
    AsciiDocSectionImpl section = PsiTreeUtil.getChildOfType(psiFile, AsciiDocSectionImpl.class);
    assertNotNull(section);
    assertEquals("Section Title", section.getTitle());
    assertEquals("== Section Title [[id]]", section.getFoldedSummary());
    assertNotNull(section.getBlockId());
  }

  public void testLinkInlineMacro() {
    PsiFile psiFile = configureByAsciiDoc("some text link:file#anchor[Text] another text");
    AsciiDocLink link = PsiTreeUtil.getChildOfType(PsiTreeUtil.getChildOfType(psiFile, AsciiDocBlock.class), AsciiDocLink.class);
    assertNotNull(link);
  }

  public void testUrlInline() {
    PsiFile psiFile = configureByAsciiDoc("some text http://www.gmx.net[Text] another text");
    AsciiDocUrl link = PsiTreeUtil.getChildOfType(PsiTreeUtil.getChildOfType(psiFile, AsciiDocBlock.class), AsciiDocUrl.class);
    assertNotNull(link);
    assertNotNull(link.getReference());
  }

  public void testUndelimitedBlockEndsAtBlankLink() {
    PsiFile psiFile = configureByAsciiDoc("[example]\nhttp://www.gmx.net\n\nTest");
    AsciiDocBlock block = PsiTreeUtil.getChildOfType(psiFile, AsciiDocBlock.class);
    assertNotNull(block);
  }

  public void testReferenceForAttribute() {
    // given...
    PsiFile psiFile = configureByAsciiDoc(":myattr:\n{myattr}");

    // then...
    AsciiDocAttributeDeclaration declaration = PsiTreeUtil.getChildOfType(psiFile, AsciiDocAttributeDeclaration.class);
    AsciiDocAttributeReference reference = PsiTreeUtil.getChildOfType(PsiTreeUtil.getChildOfType(psiFile, AsciiDocBlock.class), AsciiDocAttributeReference.class);
    assertNotNull("declaration should exist", declaration);
    assertEquals("declaration should have name 'myattr'", "myattr", declaration.getAttributeName());
    assertNotNull("reference should exist", reference);
    assertEquals("reference should have one reference", 1, reference.getReferences().length);
    AsciiDocAttributeDeclarationName resolved = (AsciiDocAttributeDeclarationName) reference.getReferences()[0].resolve();
    assertNotNull("reference should resolve", resolved);
    assertEquals("reference should resolve to 'myattr'", "myattr", resolved.getName());
  }

  public void testValueForAttributeValue() {
    // given...
    PsiFile psiFile = configureByAsciiDoc(":myattr: Hi \\\n ho");

    // then...
    AsciiDocAttributeDeclaration declaration = PsiTreeUtil.getChildOfType(psiFile, AsciiDocAttributeDeclaration.class);
    assertNotNull("declaration should exist", declaration);
    assertEquals("declaration should have value 'Hi ho'", "Hi ho", declaration.getAttributeValue());
  }

  public void testUnsetForAttribute() {
    // given...
    PsiFile psiFile = configureByAsciiDoc(":myattr!:");

    // then...
    AsciiDocAttributeDeclarationImpl declaration = PsiTreeUtil.getChildOfType(psiFile, AsciiDocAttributeDeclarationImpl.class);
    assertNotNull("declaration exists", declaration);
    assertTrue("declaration is of unset type", declaration.isUnset());
  }

  public void testNestedReferenceInInclude() {
    // given...
    PsiFile psiFile = configureByAsciiDoc(":file: aaa.adoc\n:val: {file}\ninclude::{val}[]");

    // then...
    AsciiDocBlockMacro macro = PsiTreeUtil.getChildOfType(psiFile, AsciiDocBlockMacro.class);
    assertNotNull("macro should exist", macro);
    assertEquals("macro should have one reference", 1, macro.getReferences().length);
    AsciiDocFile resolved = (AsciiDocFile) macro.getReferences()[0].resolve();
    assertNotNull("macro should resolve", resolved);
    assertEquals("macro should resolve to file 'aaa.adoc'", "aaa.adoc", resolved.getName());
  }

  public void testIncludeWithPreBlock() {
    // given...
    PsiFile psiFile = configureByAsciiDoc("[[id]]\ninclude::aaa.adoc[]");

    // then...
    AsciiDocBlockMacro macro = PsiTreeUtil.getChildOfType(psiFile, AsciiDocBlockMacro.class);
    assertNotNull("macro should exist", macro);
    assertEquals("macro should have one reference", 1, macro.getReferences().length);
    AsciiDocFile resolved = (AsciiDocFile) macro.getReferences()[0].resolve();
    assertNotNull("macro should resolve", resolved);
    assertEquals("macro should resolve to file 'aaa.adoc'", "aaa.adoc", resolved.getName());
  }

  public void testFrontmatter() {
    // given...
    PsiFile psiFile = configureByAsciiDoc("---\nhi: ho\n---");

    // then...
    AsciiDocFrontmatter frontmatter = PsiTreeUtil.getChildOfType(psiFile, AsciiDocFrontmatter.class);
    assertNotNull("frontmatter should exist", frontmatter);
  }

  public void testListSeparatedByComment() {
    // given...
    PsiFile psiFile = configureByAsciiDoc("""
      * list 1
      * another item

      // break

      . not a nested item
      """);

    // then...
    AsciiDocList[] lists = PsiTreeUtil.getChildrenOfType(psiFile, AsciiDocList.class);
    Assertions.assertThat(lists).describedAs("two separated lists").hasSize(2);
  }

  public void testIncludeWithTag() {
    // given...
    PsiFile psiFile = configureByAsciiDoc("include::aaa.adoc[tags=hi]");

    // then...
    Collection<AsciiDocIncludeTagInDocument> includeTags = PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocIncludeTagInDocument.class);
    assertEquals("macro should have one include tag", 1, includeTags.size());
  }

  public void testAttributeInBlockMacroInListing() {
    // given...
    PsiFile psiFile = configureByAsciiDoc(":file: aaa.adoc\n----\ninclude::{file}[]\n----\n");

    // then...
    AsciiDocBlockMacro macro = PsiTreeUtil.getChildOfType(PsiTreeUtil.getChildOfType(psiFile, AsciiDocListing.class), AsciiDocBlockMacro.class);
    assertNotNull("macro should exist", macro);
    assertEquals("macro should have one reference", 1, macro.getReferences().length);
    AsciiDocFile resolved = (AsciiDocFile) macro.getReferences()[0].resolve();
    assertNotNull("macro should resolve", resolved);
    assertEquals("macro should resolve to file 'aaa.adoc'", "aaa.adoc", resolved.getName());
  }

  @SuppressWarnings({"rawtypes", "unchecked"})
  public void testSpellCheck() {
    // given...
    PsiFile psiFile = configureByAsciiDoc("""
      // not within block, therefore separate elements
      **A**nother

      // within block, therefore split by word breaks
      == Heading
      **E**quivalent **M**odulo
      TEXTfootnote:[This is a footnote]
      kbd:[Keyboard]
      btn:[Button]
      a{nbsp}blank
      em{empty}pty
      normal1^super^
      normal2~sub~
      A <<id,reftext>>.
      |===
      | Cell contents.
      |===""");

    AsciiDocSpellcheckingStrategy spellcheckingStrategy = new AsciiDocSpellcheckingStrategy();

    List<String> tokens = new ArrayList<>();
    TokenConsumer tk = new TokenConsumer() {
      @Override
      public void consumeToken(PsiElement element, String text, boolean useRename, int offset, TextRange rangeToCheck, Splitter splitter) {
        tokens.add(text);
      }
    };
    psiFile.accept(new PsiElementVisitor() {
      @Override
      public void visitElement(@NotNull PsiElement element) {
        Tokenizer tokenizer = spellcheckingStrategy.getTokenizer(element);
        tokenizer.tokenize(element, tk);
        element.acceptChildren(this);
      }
    });
    // for now headings prefix and comment prefix remain in the text, as the spell checker will ignore them anyway
    Assertions.assertThat(tokens).containsExactlyInAnyOrder("// not within block, therefore separate elements",
      "Another",
      "// within block, therefore split by word breaks",
      "Equivalent",
      "Modulo",
      "TEXT",
      "Button",
      "A",
      "reftext.",
      "== Heading",
      "This",
      "is",
      "a",
      "footnote",
      "a",
      "blank",
      "empty",
      "normal1",
      "normal2",
      "sub",
      "super",
      "Cell",
      "contents.");
  }

  public void testGrammarCheck() {
    PsiFile psiFile = configureByAsciiDoc("// comment with some text\n" +
      "== A heading\n" +
      ":description: attribute \\\ncontinuation\n" +
      "Textfootnote:[A footnote.] with a footnote.\n" +
      "A '`test`' test`'s\n" +
      "\n" +
      "An old heading\n" +
      "+++++++++++++\n" +
      "A <<id,reftext>>.\n" +
      "A xref:file.adoc[link].\n" +
      "An email@example.com.\n" +
      "An mailto:email@address.com[email with text].\n" +
      "A http://example.com URL.\n" +
      "A http://example.com[URL with text].\n" +
      "A link:http://example.com[URL with text as link].\n" +
      "\n" +
      "Definition:: Text" +
      "\n" +
      "* List item" +
      "\n" +
      "Something \"`quoted`\"\n" +
      "|===\n" +
      "| Cell Content.\n" +
      "|===");

    Set<String> texts = new HashSet<>();
    Set<TextContent.TextDomain> textContents = new HashSet<>();
    textContents.add(TextContent.TextDomain.COMMENTS);
    textContents.add(TextContent.TextDomain.DOCUMENTATION);
    textContents.add(TextContent.TextDomain.PLAIN_TEXT);

    PsiElementVisitor myVisitor = new PsiElementVisitor() {
      @Override
      public void visitElement(@NotNull PsiElement element) {
        List<TextContent> textAt = TextExtractor.findTextsAt(element, textContents);
        for (TextContent textContent : textAt) {
          String text = textContent.toString().trim();
          for (String line : text.split("\\n", -1)) {
            if (!line.isEmpty()) {
              texts.add(line);
            }
          }
        }
        PsiElement child = element.getFirstChild();
        while (child != null) {
          visitElement(child);
          child = child.getNextSibling();
        }
      }
    };
    psiFile.accept(myVisitor);
    Assertions.assertThat(texts).containsExactlyInAnyOrder(
      "A heading",
      "attribute continuation",
      "Cell Content.",
      "Text with a footnote.",
      "A 'test' test's",
      "A reftext.",
      "An old heading",
      "comment with some text",
      "A footnote.",
      "A link.",
      "Definition",
      "Text",
      "List item",
      "A URL with text as link.",
      "A URL with text.",
      "An email@example.com.",
      "An email with text.",
      "A http://example.com URL.",
      "Something quoted"
    );

  }

  public void testGrammarStringStripBlanks() {
    // given...
    PsiFile psiFile = configureByAsciiDoc("== Heading\n\nthis  test\n\n");
    AsciiDocSection section = PsiTreeUtil.getChildOfType(psiFile, AsciiDocSection.class);
    AsciiDocBlock block = PsiTreeUtil.getChildOfType(section, AsciiDocBlock.class);
    Assertions.assertThat(block).isNotNull();

    // when...
    TextContent sectionResult = new AsciiDocGrazieTextExtractor().buildTextContent(block, Set.of(TextContent.TextDomain.PLAIN_TEXT));
    TextContent blockResult = new AsciiDocGrazieTextExtractor().buildTextContent(block, Set.of(TextContent.TextDomain.PLAIN_TEXT));

    // then...
    // ... IntelliJ 2021.2 will trim beginning and end blanks, and the grammar part should trim the spaces
    Assertions.assertThat(sectionResult).isNotNull();
    Assertions.assertThat(blockResult).isNotNull();
    Assertions.assertThat(blockResult.toString()).isEqualTo("this test");
  }

  public void testNestedAttribute() {
    // given...
    PsiFile psiFile = configureByAsciiDoc(":myattr: {otherattr}val");

    // then...
    AsciiDocAttributeDeclaration declaration = PsiTreeUtil.getChildOfType(psiFile, AsciiDocAttributeDeclaration.class);
    AsciiDocAttributeReference reference = PsiTreeUtil.getChildOfType(declaration, AsciiDocAttributeReference.class);
    assertNotNull("declaration should exist", declaration);
    assertNotNull("reference should exist", reference);
  }

  public void testDesc() {
    // given...
    PsiFile psiFile = configureByAsciiDoc(":myattr: {otherattr}val");

    // then...
    AsciiDocAttributeDeclaration declaration = PsiTreeUtil.getChildOfType(psiFile, AsciiDocAttributeDeclaration.class);
    AsciiDocAttributeReference reference = PsiTreeUtil.getChildOfType(declaration, AsciiDocAttributeReference.class);
    assertNotNull("declaration should exist", declaration);
    assertNotNull("reference should exist", reference);
  }

  public void testXrefAndReferenceInFootnoteResolution() {
    // given...
    @SuppressWarnings({"AsciiDocAnchorWithoutId", "AsciiDocXrefWithNaturalCrossReference"})
    PsiFile psiFile = configureByAsciiDoc("Text footnote:[see xref:_a_section[] and <<A Section>>. Done] more\n\n== A Section\n");

    // then...
    var elements = new ArrayList<PsiElement>(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocLink.class));
    elements.addAll(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocRef.class));
    Assertions.assertThat(elements).hasSize(2);
    for (PsiElement element : elements) {
      PsiReference[] references = element.getReferences();
      Assertions.assertThat(references).hasSize(1);
      assertNotNull("declaration should exist", references[0].resolve());
    }
  }

  public void testFootnoteWithFormattingUrlAndMacroAndBlockSyntaxLikeText() {
    // given...
    PsiFile psiFile = configureByAsciiDoc("Text footnote:[== *bold* http://example.com[a link] and kbd:[Ctrl+C]] more\n");

    // then...
    Assertions.assertThat(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocTextQuoted.class)).hasSize(1);
    Assertions.assertThat(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocUrl.class)).hasSize(1);
    Assertions.assertThat(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocSection.class)).isEmpty();
    Assertions.assertThat(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocInlineMacro.class)).hasSize(2);
  }

  public void testFootnoteContentIsHighlighted() {
    // given...
    configureByAsciiDoc("Text footnote:[see xref:file2.adoc[text] and kbd:[Ctrl]] more\n");

    // when...
    var highlighted = myFixture.doHighlighting().stream()
      .filter(i -> i.forcedTextAttributesKey != null)
      .map(i -> myFixture.getFile().getText().substring(i.getStartOffset(), i.getEndOffset()) + "=" + i.forcedTextAttributesKey.getExternalName())
      .collect(Collectors.toList());

    // then...
    Assertions.assertThat(highlighted).contains("xref:=ASCIIDOC_MARKER", "kbd:=ASCIIDOC.INLINE_MACRO_ID");
  }

  public void testMultiLineFootnoteDoesNotInterpretBlockSyntax() {
    // given...
    PsiFile psiFile = configureByAsciiDoc("Text footnote:[first line\n* not a list\n== not heading\n----\nsecond] more\n");

    // then...
    Assertions.assertThat(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocList.class)).isEmpty();
    Assertions.assertThat(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocSection.class)).isEmpty();
    Assertions.assertThat(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocInlineMacro.class)).hasSize(1);
    Assertions.assertThat(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocInlineMacro.class).iterator().next().getText())
      .endsWith("second]");
    Assertions.assertThat(psiFile.getText()).endsWith("more\n");
  }

  public void testMultiLineFootnoteWithMultiLineMacroText() {
    // given...
    PsiFile psiFile = configureByAsciiDoc("Text footnote:[in note\nmulti xref:b.adoc[a\nb] and a [[anchor]]\nhttps://x.org[the\nlink] done] more\n");

    // then...
    Assertions.assertThat(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocLink.class)).hasSize(1);
    Assertions.assertThat(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocUrl.class)).hasSize(1);
    Assertions.assertThat(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocInlineMacro.class)).hasSize(1);
    Assertions.assertThat(PsiTreeUtil.findChildrenOfType(psiFile, AsciiDocInlineMacro.class).iterator().next().getText())
      .endsWith("done]");
  }

  public void testXrefResolution() {
    // given...
    @SuppressWarnings({"AsciiDocAnchorWithoutId", "AsciiDocXrefWithNaturalCrossReference"})
    PsiFile psiFile = configureByAsciiDoc("xref:A Section[]\n<<A Section>>\nxref:_a_section[]\n\n== A Section\n");

    // then...
    AsciiDocLink[] links = PsiTreeUtil.getChildrenOfType(PsiTreeUtil.getChildOfType(psiFile, AsciiDocBlock.class), AsciiDocLink.class);
    assertNotNull(links);
    for (AsciiDocLink link : links) {
      PsiReference[] references = link.getReferences();
      Assertions.assertThat(references).hasSize(1);
      PsiElement declaration = references[0].resolve();
      assertNotNull("declaration should exist", declaration);
    }
  }

  @Override
  protected String getTestDataPath() {
    return new File("build/resources/test/testData/" + getBasePath()).getAbsolutePath() + "/psi/";
  }

  public void testGradleSnippets() {
    // given...
    PsiFile[] psiFile = myFixture.configureByFiles(
      getTestName(true) + "/src/docs/asciidoc/apidocs.adoc",
      getTestName(true) + "/build.gradle",
      getTestName(true) + "/build/generated-snippets/example/curl-request.adoc"
    );
    AsciiDocBlockMacro[] macros = PsiTreeUtil.getChildrenOfType(psiFile[0], AsciiDocBlockMacro.class);
    Objects.requireNonNull(macros);
    assertSize(2, macros);

    assertReferencesResolve(macros[0], 1);
    assertReferencesResolve(macros[1], 3);
  }

  public void testGradleKtsSnippets() {
    // given...
    PsiFile[] psiFile = myFixture.configureByFiles(
      getTestName(true) + "/src/docs/asciidoc/apidocs.adoc",
      getTestName(true) + "/build.gradle.kts",
      getTestName(true) + "/build/generated-snippets/example/curl-request.adoc"
    );
    AsciiDocBlockMacro[] macros = PsiTreeUtil.getChildrenOfType(psiFile[0], AsciiDocBlockMacro.class);
    Objects.requireNonNull(macros);
    assertSize(2, macros);

    assertReferencesResolve(macros[0], 1);
    assertReferencesResolve(macros[1], 3);
  }

  public void testReturnListOfCanonicalPathsOfExtensionFiles() {
    // given...
    ArrayList<VirtualFile> expected = new ArrayList<>();
    expected.add(myFixture.copyFileToProject(getTestName(true) + "/.asciidoctor/lib/test.jar", ".asciidoctor/lib/test.jar"));
    expected.add(myFixture.copyFileToProject(getTestName(true) + "/.asciidoctor/lib/test.rb", ".asciidoctor/lib/test.rb"));

    // when...
    AsciiDocExtensionService extensionService = ApplicationManager.getApplication().getService(AsciiDocExtensionService.class);
    List<String> result = extensionService.getExtensions(myFixture.getProject());

    // then...
    Assertions.assertThat(expected.stream().map(VirtualFile::getPath).collect(Collectors.toList())).containsExactlyInAnyOrderElementsOf(result);
  }


  public void testMavenSnippets() {
    // given...
    PsiFile[] psiFile = myFixture.configureByFiles(
      getTestName(true) + "/src/docs/asciidoc/apidocs.adoc",
      getTestName(true) + "/pom.xml",
      getTestName(true) + "/target/generated-snippets/example/curl-request.adoc"
    );
    AsciiDocBlockMacro[] macros = PsiTreeUtil.getChildrenOfType(psiFile[0], AsciiDocBlockMacro.class);
    Objects.requireNonNull(macros);
    assertSize(2, macros);
    assertReferencesResolve(macros[0], 1);
    assertReferencesResolve(macros[1], 3);
  }

  @SuppressWarnings("checkstyle:MethodLength")
  public void testAntoraModule() {
    // given...
    PsiFile[] psiFile = myFixture.configureByFiles(
      getTestName(true) + "/componentV1/modules/ROOT/pages/test.adoc",
      getTestName(true) + "/componentV1/modules/ROOT/pages/page-in-root.adoc",
      getTestName(true) + "/componentV1/modules/ROOT/pages/sub/page-in-sub.adoc",
      getTestName(true) + "/componentV1/modules/ROOT/pages/sub/include-in-sub.adoc",
      getTestName(true) + "/componentV1/modules/ROOT/attachments/attachment.txt",
      getTestName(true) + "/componentV1/modules/ROOT/attachments/attachment-in-root.txt",
      getTestName(true) + "/componentV1/modules/ROOT/examples/example.txt",
      getTestName(true) + "/componentV1/modules/ROOT/images/image.txt",
      getTestName(true) + "/componentV1/modules/ROOT/images/image-in-root.txt",
      getTestName(true) + "/componentV1/modules/ROOT/partials/part.adoc",
      getTestName(true) + "/componentV1/modules/module/pages/page.adoc",
      getTestName(true) + "/componentV1/modules/module/partials/partial.adoc",
      getTestName(true) + "/componentV1/modules/ROOT/nav.adoc",
      getTestName(true) + "/componentV1/antora.yml",
      getTestName(true) + "/componentV2/modules/ROOT/pages/test.adoc",
      getTestName(true) + "/componentV2/modules/module/pages/test.adoc",
      getTestName(true) + "/componentV2/antora.yml",
      getTestName(true) + "/componentVnull/modules/ROOT/pages/test.adoc",
      getTestName(true) + "/componentVnull/antora.yml",
      getTestName(true) + "/othercomponentV1/modules/module1/pages/test.adoc",
      getTestName(true) + "/othercomponentV1/antora.yml",
      getTestName(true) + "/othercomponentV2/modules/module2/pages/test.adoc",
      getTestName(true) + "/othercomponentV2/antora.yml",
      getTestName(true) + "/antora-playbook.yml"
    );

    List<AttributeDeclaration> attributes = AsciiDocUtil.findAttributes(psiFile[0].getProject(), psiFile[0].getFirstChild());

    assertTrue(attributes.contains(new AsciiDocAttributeDeclarationDummy("partialsdir", "/src/antoraModule/componentV1/modules/ROOT/partials")));
    assertTrue(attributes.contains(new AsciiDocAttributeDeclarationDummy("imagesdir", "/src/antoraModule/componentV1/modules/ROOT/images")));
    assertTrue(attributes.contains(new AsciiDocAttributeDeclarationDummy("attachmentsdir", "/src/antoraModule/componentV1/modules/ROOT/attachments")));
    assertTrue(attributes.contains(new AsciiDocAttributeDeclarationDummy("examplesdir", "/src/antoraModule/componentV1/modules/ROOT/examples")));
    assertTrue(attributes.contains(new AsciiDocAttributeDeclarationDummy("myattr", "myval")));
    assertTrue(attributes.contains(new AsciiDocAttributeDeclarationDummy("pbkey", "pbval")));
    assertTrue(attributes.contains(new AsciiDocAttributeDeclarationDummy("pbsoftkey", "pbsoftval@")));

    AsciiDocBlockMacro[] macros = PsiTreeUtil.getChildrenOfType(psiFile[0], AsciiDocBlockMacro.class);
    assertNotNull(macros);
    assertSize(5, macros);

    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "1.0@my-component:ROOT:test.adoc", "page"), "/src/antoraModule/componentV1/modules/ROOT/pages/test.adoc");
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "my-component:ROOT:test.adoc", "page"), "/src/antoraModule/componentVnull/modules/ROOT/pages/test.adoc");
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "my-component::test.adoc", "page"), "/src/antoraModule/componentVnull/modules/ROOT/pages/test.adoc");
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "ROOT:test.adoc", "page"), "/src/antoraModule/componentV1/modules/ROOT/pages/test.adoc");
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "ROOT:page$test.adoc", null), "/src/antoraModule/componentV1/modules/ROOT/pages/test.adoc");
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "page$test.adoc", null), "/src/antoraModule/componentV1/modules/ROOT/pages/test.adoc");
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "test.adoc", "page"), "/src/antoraModule/componentV1/modules/ROOT/pages/test.adoc");
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "1.0@test.adoc", "page"), "/src/antoraModule/componentV1/modules/ROOT/pages/test.adoc");
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "2.0@test.adoc", "page"), "/src/antoraModule/componentV2/modules/ROOT/pages/test.adoc");
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "_@test.adoc", "page"), "/src/antoraModule/componentVnull/modules/ROOT/pages/test.adoc");
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "2.0@my-component:module:test.adoc", "page"), "/src/antoraModule/componentV2/modules/module/pages/test.adoc");

    // image
    assertReferencesResolve(macros[0], 1);

    // Test variants
    ArrayList<String> items = new ArrayList<>();
    for (Object variant : macros[0].getFileReference().getVariants()) {
      if (variant instanceof LookupElementBuilder lb) {
        items.add(lb.getLookupString());
      }
    }

    // Both with an without version number is listed here for the latest module
    assertContainsElements(items, Set.of("1.0@other-component:module1", "2.0@other-component:module2", "other-component:module2"));
    // This module doesn't exist in the latest version
    assertDoesntContain(items, Set.of("other-component:module1"));

    // examples include
    assertReferencesResolve(macros[1], 2);

    // partials include
    assertReferencesResolve(macros[2], 2);

    // part include via module
    assertReferencesResolve(macros[3], 3);
    assertEquals("1.0@my-component:ROOT", macros[3].getReferences()[0].getCanonicalText());
    assertEquals("partial", macros[3].getReferences()[1].getCanonicalText());
    assertEquals("part.adoc", macros[3].getReferences()[2].getCanonicalText());

    ArrayList<AsciiDocLink> urls = new ArrayList<>();
    for (AsciiDocBlock block : Objects.requireNonNull(PsiTreeUtil.getChildrenOfType(psiFile[0], AsciiDocBlock.class))) {
      AsciiDocLink[] links = PsiTreeUtil.getChildrenOfType(block, AsciiDocLink.class);
      if (links != null) {
        urls.addAll(Arrays.asList(links));
      }
    }

    assertSize(12, urls);

    // link
    assertReferencesResolve(urls.get(0), 2);

    // xref to attachment
    assertReferencesResolve(urls.get(1), 2);

    // xref to page in other module
    assertReferencesResolve(urls.get(2), 2);

    // xref to old page name
    assertReferencesResolve(urls.get(3), 1);

    // xref to old page name with anchor
    assertReferencesResolve(urls.get(4), 2);

    // xref with attribute
    assertReferencesResolve(urls.get(6), 1);

    // xref page in sub
    assertReferencesResolve(urls.get(9), 2);

    // xref page relative
    assertReferencesResolve(urls.get(10), 4);

    // xref page relative
    assertReferencesResolve(urls.get(11), 2);

    urls.clear();

    for (AsciiDocBlock block : Objects.requireNonNull(PsiTreeUtil.getChildrenOfType(psiFile[11], AsciiDocBlock.class))) {
      AsciiDocLink[] links = PsiTreeUtil.getChildrenOfType(block, AsciiDocLink.class);
      if (links != null) {
        urls.addAll(Arrays.asList(links));
      }
    }

    assertSize(6, urls);

    // xref to page
    assertReferencesResolve(urls.get(0), 1);

    // xref to module
    assertReferencesResolve(urls.get(1), 2);

    // xref to component and module
    assertReferencesResolve(urls.get(2), 2);

    // xref to attachment
    assertReferencesResolve(urls.get(3), 2);

    // xref to component module and family
    assertReferencesResolve(urls.get(4), 3);

    // xref to component module in sub folder
    assertReferencesResolve(urls.get(5), 3);

    urls.clear();

    macros = PsiTreeUtil.getChildrenOfType(psiFile[2], AsciiDocBlockMacro.class);
    assertNotNull(macros);
    assertSize(2, macros);

    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "include-in-sub.adoc", "page"), "/src/antoraModule/componentV1/modules/ROOT/pages/sub/include-in-sub.adoc");
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "./include-in-sub.adoc", "page"), "/src/antoraModule/componentV1/modules/ROOT/pages/sub/include-in-sub.adoc");

    for (AsciiDocList list : Objects.requireNonNull(PsiTreeUtil.getChildrenOfType(psiFile[12], AsciiDocList.class))) {
      for (AsciiDocListItem listItem : Objects.requireNonNull(PsiTreeUtil.getChildrenOfType(list, AsciiDocListItem.class))) {
        AsciiDocLink[] links = PsiTreeUtil.getChildrenOfType(listItem, AsciiDocLink.class);
        if (links != null) {
          urls.addAll(Arrays.asList(links));
        }
      }
    }

    assertSize(3, urls);

    // xref to page
    assertReferencesResolve(urls.get(0), 1);

    // xref to module
    assertReferencesResolve(urls.get(1), 2);

    // xref in sub
    assertReferencesResolve(urls.get(1), 2);

  }

  public void testAntoraPrefixInExcludedFolder() {
    myFixture.addFileToProject("excluded/comp/antora.yml", "name: my-component\nversion: '1.0'\n");
    myFixture.addFileToProject("excluded/comp/modules/ROOT/partials/a.adoc", "content");
    PsiFile page = myFixture.addFileToProject("excluded/comp/modules/ROOT/pages/test.adoc", "include::partial$a.adoc[]");
    VirtualFile excluded = myFixture.findFileInTempDir("excluded");
    com.intellij.openapi.roots.ModuleRootModificationUtil.updateExcludedFolders(getModule(), myFixture.getTempDirFixture().getFile(""),
      List.of(), List.of(excluded.getUrl()));
    assertTrue(com.intellij.openapi.roots.ProjectRootManager.getInstance(getProject()).getFileIndex().isExcluded(page.getVirtualFile()));

    AsciiDocBlockMacro[] macros = PsiTreeUtil.getChildrenOfType(page, AsciiDocBlockMacro.class);
    assertNotNull(macros);
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "partial$a.adoc", "page"), "/src/excluded/comp/modules/ROOT/partials/a.adoc");
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(macros[0], "my-component:ROOT:partial$a.adoc", "page"), "/src/excluded/comp/modules/ROOT/partials/a.adoc");
    // other components in excluded folders are still not discovered
    assertEquals(List.of("other-component:ROOT:partial$a.adoc"), AsciiDocUtil.replaceAntoraPrefix(macros[0], "other-component:ROOT:partial$a.adoc", "page"));
  }

  public void testAntoraRelativeResources() {
    // given...
    PsiFile[] psiFile = myFixture.configureByFiles(
      getTestName(true) + "/modules/ROOT/pages/sub/test.adoc",
      getTestName(true) + "/modules/ROOT/pages/sub/page.adoc",
      getTestName(true) + "/modules/ROOT/attachments/sub/attachment.txt",
      getTestName(true) + "/modules/ROOT/images/sub/image.txt",
      getTestName(true) + "/antora.yml"
    );

    AsciiDocBlock[] blocks = PsiTreeUtil.getChildrenOfType(psiFile[0], AsciiDocBlock.class);
    assertNotNull(blocks);

    AsciiDocLink[] links = PsiTreeUtil.getChildrenOfType(blocks[0], AsciiDocLink.class);
    assertNotNull(links);
    assertSize(3, links);

    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(links[0], "./page.adoc", "page"), "/src/antoraRelativeResources/modules/ROOT/pages/sub/page.adoc");
    assertSingleListEntry(AsciiDocUtil.replaceAntoraPrefix(links[0], "my-component::./page.adoc", "page"), "/src/antoraRelativeResources/modules/ROOT/pages/sub/page.adoc");

    assertReferencesResolve(links[0], 3);
    assertReferencesResolve(links[1], 2);

    AsciiDocInlineMacro[] inlineMacros = PsiTreeUtil.getChildrenOfType(blocks[1], AsciiDocInlineMacro.class);
    assertNotNull(inlineMacros);
    assertSize(1, inlineMacros);

    assertReferencesResolve(inlineMacros[0], 2);

    assertReferencesResolve(blocks[2], 2);
  }


  @SuppressWarnings("ConstantConditions")
  public void testAntoraComponentResolve() {
    // given...
    PsiFile[] psiFile = myFixture.configureByFiles(
      getTestName(true) + "/antora.yml",
      getTestName(true) + "/modules/ROOT/pages/index.adoc",
      getTestName(true) + "/modules/ROOT/nav.adoc"
    );


    YAMLSequence nav = (YAMLSequence) ((YAMLBlockMappingImpl) psiFile[0].getChildren()[0].getChildren()[0]).getKeyValueByKey("nav").getValue();
    assertReferencesResolve(nav.getItems().get(0).getValue(), 3);

    YAMLQuotedTextImpl startPage = (YAMLQuotedTextImpl) ((YAMLBlockMappingImpl) psiFile[0].getChildren()[0].getChildren()[0]).getKeyValueByKey("start_page").getValue();

    PsiReference startPageReference = startPage.getReferences()[1];
    assertNotNull("reference didn't resolve: '" + startPageReference.getRangeInElement().substring(startPage.getText()) + "' in '" + startPage.getText() + "'", startPageReference.resolve());
  }

  private void assertReferencesResolve(PsiElement element, int numberOfReferences) {
    assertSize(numberOfReferences, element.getReferences());
    for (PsiReference reference : element.getReferences()) {
      if (reference instanceof PsiPolyVariantReference psiPolyVariantReference) {
        assertTrue("reference didn't resolve: '" + reference.getRangeInElement().substring(element.getText()) + "' in '" + element.getText() + "'", psiPolyVariantReference.multiResolve(false).length > 0);
      } else {
        assertNotNull("reference didn't resolve: '" + reference.getRangeInElement().substring(element.getText()) + "' in '" + element.getText() + "'", reference.resolve());
      }
    }
  }

  @SuppressWarnings("checkstyle:AvoidNestedBlocks")
  public void testAntoraImageXref() {
    // given...
    PsiFile[] psiFile = myFixture.configureByFiles(
      getTestName(true) + "/modules/ROOT/pages/index.adoc",
      getTestName(true) + "/modules/ROOT/images/image.txt",
      getTestName(true) + "/antora.yml"
    );

    AsciiDocBlockMacro[] macros = PsiTreeUtil.getChildrenOfType(psiFile[0].getChildren()[0], AsciiDocBlockMacro.class);
    assertNotNull(macros);
    assertSize(3, macros);

    {
      AsciiDocAttributeInBrackets[] attributes = PsiTreeUtil.getChildrenOfType(macros[0], AsciiDocAttributeInBrackets.class);
      assertNotNull(attributes);
      assertSize(1, attributes);

      assertSize(1, attributes[0].getReferences());
      assertInstanceOf(attributes[0].getReferences()[0].resolve(), AsciiDocBlockIdImpl.class);
    }

    {
      AsciiDocAttributeInBrackets[] attributes = PsiTreeUtil.getChildrenOfType(macros[1], AsciiDocAttributeInBrackets.class);
      assertNotNull(attributes);
      assertSize(1, attributes);

      assertSize(2, attributes[0].getReferences());
      assertInstanceOf(attributes[0].getReferences()[0].resolve(), PsiDirectory.class);
      assertInstanceOf(attributes[0].getReferences()[1].resolve(), PsiFile.class);
    }

    {
      assertSize(1, macros[2].getReferences());
      assertInstanceOf(macros[2].getReferences()[0].resolve(), PsiFile.class);
    }

  }

  private void assertSingleListEntry(List<String> list, String entry) {
    assertSize(1, list);
    assertEquals(entry, list.get(0));
  }

  private PsiFile configureByAsciiDoc(@Language("asciidoc") String text) {
    return myFixture.configureByText(AsciiDocFileType.INSTANCE, text);
  }

  public void testLinkSpecialFilenames() {
    // given...
    //noinspection UnnecessaryUnicodeEscape
    PsiFile[] psiFile = myFixture.configureByFiles(
      getTestName(true) + "/test.adoc",
      getTestName(true) + "/special_filename_\u00E4\u00DF_(),.adoc",
      getTestName(true) + "/filename with blanks.adoc"
    );

    AsciiDocLink[] links = PsiTreeUtil.getChildrenOfType(psiFile[0].getFirstChild(), AsciiDocLink.class);

    if (links != null) {
      for (AsciiDocLink link : links) {
        assertReferencesResolve(link, 1);
      }
    }
  }

}
