/*
 * Copyright 2013-2026 consulo.io
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.jetbrains.rest.spellchecker;

import com.jetbrains.rest.RestElementTypes;
import com.jetbrains.rest.RestLanguage;
import com.jetbrains.rest.RestTokenTypes;
import consulo.annotation.access.RequiredReadAction;
import consulo.annotation.component.ExtensionImpl;
import consulo.document.util.TextRange;
import consulo.language.Language;
import consulo.language.ast.IElementType;
import consulo.language.ast.TokenSet;
import consulo.language.psi.PsiElement;
import consulo.language.psi.PsiFile;
import consulo.language.psi.PsiUtilCore;
import consulo.language.spellcheker.text.TextContent;
import consulo.language.spellcheker.text.TextContentBuilder;
import consulo.language.spellcheker.text.TextExtractor;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts natural language text from reStructuredText: paragraphs and section titles as plain text, {@code ..} comments as comments.
 * Directives, field lists, literal blocks, hyperlink targets and inline literals/roles/references are not checked.
 */
@ExtensionImpl
public class RestTextExtractor extends TextExtractor {
    private static final TokenSet PARAGRAPH_PARTS = TokenSet.create(
        RestElementTypes.LINE_TEXT,
        RestElementTypes.FIELD_LIST,
        RestTokenTypes.WHITESPACE,
        RestTokenTypes.BOLD,
        RestTokenTypes.ITALIC,
        RestTokenTypes.FIXED,
        RestTokenTypes.INTERPRETED,
        RestTokenTypes.SPEC_SYMBOL,
        RestTokenTypes.DIRECT_HYPERLINK,
        RestTokenTypes.REFERENCE_NAME,
        RestTokenTypes.FIELD,
        RestTokenTypes.ERROR
    );

    private static final TokenSet UNKNOWN_INLINE = TokenSet.create(
        RestTokenTypes.FIXED,
        RestTokenTypes.INTERPRETED,
        RestTokenTypes.DIRECT_HYPERLINK,
        RestTokenTypes.REFERENCE_NAME,
        RestTokenTypes.SUBSTITUTION,
        RestTokenTypes.FIELD,
        RestTokenTypes.ERROR
    );

    private static final Pattern BULLET = Pattern.compile("([-*+\u2022]|#\\.|\\d+[.)]|\\(\\d+\\))[ \\t]+");
    private static final Pattern ADORNMENT_LINE = Pattern.compile("[ \\t]*[=\\-`:.'\"~^_*+#>]+[ \\t]*");

    private static final TextContentBuilder PARAGRAPH_BUILDER = TextContentBuilder.FromPsi
        .withUnknown(e -> UNKNOWN_INLINE.contains(PsiUtilCore.getElementType(e)) && !isFieldListMarker(e))
        .excluding(e -> PsiUtilCore.getElementType(e) == RestTokenTypes.SPEC_SYMBOL || isFieldListMarker(e))
        .removingIndents(" \t")
        .removingLineSuffixes(" \t");

    private static final TextContentBuilder COMMENT_BUILDER = TextContentBuilder.FromPsi
        .removingIndents(" \t")
        .removingLineSuffixes(" \t");

    @Override
    @RequiredReadAction
    protected List<TextContent> buildTextContents(PsiElement element, Set<TextContent.TextDomain> allowedDomains) {
        PsiElement topLevel = findTopLevel(element);
        if (topLevel == null) {
            return List.of();
        }

        IElementType type = PsiUtilCore.getElementType(topLevel);
        if (type == RestTokenTypes.TITLE) {
            if (!allowedDomains.contains(TextContent.TextDomain.PLAIN_TEXT)) {
                return List.of();
            }
            TextContent title = buildTitle(topLevel);
            return title == null ? List.of() : List.of(title);
        }

        if (type == RestTokenTypes.COMMENT || type == RestTokenTypes.WHITESPACE && isInsideComment(topLevel)) {
            if (!allowedDomains.contains(TextContent.TextDomain.COMMENTS)) {
                return List.of();
            }
            TextContent comment = buildComment(topLevel);
            return comment == null ? List.of() : List.of(comment);
        }

        if (PARAGRAPH_PARTS.contains(type)) {
            if (!allowedDomains.contains(TextContent.TextDomain.PLAIN_TEXT)) {
                return List.of();
            }
            return buildParagraphs(topLevel, element.getTextRange());
        }
        return List.of();
    }

    private static @Nullable PsiElement findTopLevel(PsiElement element) {
        PsiElement current = element;
        while (current != null && !(current instanceof PsiFile)) {
            PsiElement parent = current.getParent();
            if (parent instanceof PsiFile) {
                return current;
            }
            current = parent;
        }
        return null;
    }

    private static boolean isFieldListMarker(PsiElement element) {
        return PsiUtilCore.getElementType(element) == RestTokenTypes.FIELD
            && PsiUtilCore.getElementType(element.getParent()) == RestElementTypes.FIELD_LIST;
    }

    private static @Nullable TextContent buildTitle(PsiElement title) {
        String text = title.getText();
        int lineStart = 0;
        while (lineStart < text.length()) {
            int lineEnd = text.indexOf('\n', lineStart);
            if (lineEnd < 0) {
                lineEnd = text.length();
            }
            String line = text.substring(lineStart, lineEnd);
            if (!line.isBlank() && !ADORNMENT_LINE.matcher(line).matches()) {
                return TextContentBuilder.FromPsi.build(title, TextContent.TextDomain.PLAIN_TEXT, new TextRange(lineStart, lineEnd));
            }
            lineStart = lineEnd + 1;
        }
        return null;
    }

    private static boolean isInsideComment(PsiElement whitespace) {
        PsiElement prev = whitespace.getPrevSibling();
        while (prev != null && PsiUtilCore.getElementType(prev) == RestTokenTypes.WHITESPACE) {
            prev = prev.getPrevSibling();
        }
        PsiElement next = whitespace.getNextSibling();
        while (next != null && PsiUtilCore.getElementType(next) == RestTokenTypes.WHITESPACE) {
            next = next.getNextSibling();
        }
        return PsiUtilCore.getElementType(prev) == RestTokenTypes.COMMENT && PsiUtilCore.getElementType(next) == RestTokenTypes.COMMENT;
    }

    private static boolean isCommentPart(@Nullable PsiElement element) {
        IElementType type = PsiUtilCore.getElementType(element);
        return type == RestTokenTypes.COMMENT || type == RestTokenTypes.WHITESPACE;
    }

    private static @Nullable TextContent buildComment(PsiElement anchor) {
        PsiElement first = null;
        for (PsiElement e = anchor; isCommentPart(e); e = e.getPrevSibling()) {
            if (PsiUtilCore.getElementType(e) == RestTokenTypes.COMMENT) {
                first = e;
            }
        }
        PsiElement last = null;
        for (PsiElement e = anchor; isCommentPart(e); e = e.getNextSibling()) {
            if (PsiUtilCore.getElementType(e) == RestTokenTypes.COMMENT) {
                last = e;
            }
        }
        if (first == null || last == null) {
            return null;
        }
        PsiFile file = anchor.getContainingFile();
        TextRange range = new TextRange(first.getTextRange().getStartOffset(), last.getTextRange().getEndOffset());
        return COMMENT_BUILDER.build(file, TextContent.TextDomain.COMMENTS, range);
    }

    private static boolean isParagraphPart(@Nullable PsiElement element) {
        return element != null && PARAGRAPH_PARTS.contains(PsiUtilCore.getElementType(element));
    }

    @RequiredReadAction
    private static List<TextContent> buildParagraphs(PsiElement anchor, TextRange queryRange) {
        PsiElement first = anchor;
        while (isParagraphPart(first.getPrevSibling())) {
            first = first.getPrevSibling();
        }
        PsiElement last = anchor;
        while (isParagraphPart(last.getNextSibling())) {
            last = last.getNextSibling();
        }

        PsiFile file = anchor.getContainingFile();
        CharSequence text = file.getViewProvider().getContents();
        int runStart = first.getTextRange().getStartOffset();
        int runEnd = last.getTextRange().getEndOffset();

        List<TextContent> result = new ArrayList<>();
        int lineStart = runStart;
        int blockStart = -1;
        boolean skipBlock = !isAtLineStart(text, runStart);
        List<TextRange> markers = new ArrayList<>();
        while (lineStart < runEnd) {
            int lineEnd = indexOf(text, '\n', lineStart, runEnd);
            int firstChar = skipSpaces(text, lineStart, lineEnd);
            if (firstChar == lineEnd) {
                if (blockStart >= 0) {
                    addParagraph(result, file, new TextRange(blockStart, lineStart), skipBlock, markers, queryRange);
                }
                blockStart = -1;
                skipBlock = false;
                markers = new ArrayList<>();
            }
            else {
                Matcher bullet = BULLET.matcher(text).region(firstChar, lineEnd);
                boolean isBullet = bullet.lookingAt();
                boolean isFieldList = isFieldListMarker(file, firstChar);
                if (blockStart >= 0 && (isBullet || isFieldList)) {
                    addParagraph(result, file, new TextRange(blockStart, lineStart), skipBlock, markers, queryRange);
                    blockStart = -1;
                    skipBlock = false;
                    markers = new ArrayList<>();
                }
                if (blockStart < 0) {
                    blockStart = lineStart;
                    skipBlock |= isFieldList;
                    if (isBullet) {
                        markers.add(new TextRange(firstChar, bullet.end()));
                    }
                }
            }
            lineStart = lineEnd + 1;
        }
        if (blockStart >= 0) {
            addParagraph(result, file, new TextRange(blockStart, runEnd), skipBlock, markers, queryRange);
        }
        return result;
    }

    @RequiredReadAction
    private static boolean isFieldListMarker(PsiFile file, int offset) {
        PsiElement leaf = file.findElementAt(offset);
        for (PsiElement e = leaf; e != null && !(e instanceof PsiFile); e = e.getParent()) {
            if (isFieldListMarker(e)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAtLineStart(CharSequence text, int offset) {
        for (int i = offset - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == '\n') {
                return true;
            }
            if (c != ' ' && c != '\t' && c != '\r') {
                return false;
            }
        }
        return true;
    }

    private static int indexOf(CharSequence text, char c, int from, int to) {
        for (int i = from; i < to; i++) {
            if (text.charAt(i) == c) {
                return i;
            }
        }
        return to;
    }

    private static int skipSpaces(CharSequence text, int from, int to) {
        int i = from;
        while (i < to && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        return i;
    }

    private static void addParagraph(List<TextContent> result,
                                     PsiFile file,
                                     TextRange range,
                                     boolean skip,
                                     List<TextRange> markers,
                                     TextRange queryRange) {
        if (skip || !range.intersects(queryRange)) {
            return;
        }
        TextContent content = PARAGRAPH_BUILDER.build(file, TextContent.TextDomain.PLAIN_TEXT, range);
        if (content == null) {
            return;
        }

        List<TextContent.Exclusion> exclusions = new ArrayList<>();
        for (TextRange marker : markers) {
            addExclusion(exclusions, content, marker.getStartOffset(), marker.getLength(), TextContent.ExclusionKind.exclude);
        }
        PsiElement e = file.findElementAt(range.getStartOffset());
        while (e != null && e.getTextRange().getStartOffset() < range.getEndOffset()) {
            IElementType type = PsiUtilCore.getElementType(e);
            TextRange elementRange = e.getTextRange();
            if (range.contains(elementRange)) {
                if (type == RestTokenTypes.BOLD) {
                    addDelimiters(exclusions, content, elementRange, 2);
                }
                else if (type == RestTokenTypes.ITALIC) {
                    addDelimiters(exclusions, content, elementRange, 1);
                }
            }
            e = nextLeaf(e);
        }
        exclusions.sort((a, b) -> Integer.compare(a.start, b.start));
        for (int i = 1; i < exclusions.size(); i++) {
            if (exclusions.get(i - 1).end > exclusions.get(i).start) {
                result.add(content);
                return;
            }
        }
        TextContent finalContent = content.excludeRanges(exclusions);
        if (finalContent.toString().isBlank()) {
            return;
        }
        result.add(finalContent);
    }

    private static @Nullable PsiElement nextLeaf(PsiElement element) {
        PsiElement current = element;
        while (current != null && !(current instanceof PsiFile)) {
            PsiElement next = current.getNextSibling();
            if (next != null) {
                PsiElement leaf = next;
                while (leaf.getFirstChild() != null) {
                    leaf = leaf.getFirstChild();
                }
                return leaf;
            }
            current = current.getParent();
        }
        return null;
    }

    private static void addDelimiters(List<TextContent.Exclusion> exclusions, TextContent content, TextRange elementRange, int size) {
        if (elementRange.getLength() <= size * 2) {
            return;
        }
        addExclusion(exclusions, content, elementRange.getStartOffset(), size, TextContent.ExclusionKind.markup);
        addExclusion(exclusions, content, elementRange.getEndOffset() - size, size, TextContent.ExclusionKind.markup);
    }

    private static void addExclusion(List<TextContent.Exclusion> exclusions,
                                     TextContent content,
                                     int fileOffset,
                                     int length,
                                     TextContent.ExclusionKind kind) {
        Integer start = content.fileOffsetToText(fileOffset);
        if (start == null || start + length > content.length()) {
            return;
        }
        exclusions.add(new TextContent.Exclusion(start, start + length, kind));
    }

    @Override
    public Language getLanguage() {
        return RestLanguage.INSTANCE;
    }
}
