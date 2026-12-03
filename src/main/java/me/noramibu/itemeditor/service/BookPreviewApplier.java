package me.noramibu.itemeditor.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.FilteredTextUtil;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.TextComponentUtil;
import me.noramibu.itemeditor.util.ValidationUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.WritableBookContent;
import net.minecraft.world.item.component.WrittenBookContent;

final class BookPreviewApplier extends AbstractPreviewApplierSupport implements ItemPreviewApplier {

    @Override
    public void apply(ItemPreviewApplyContext context) {
        var book = context.state().book;
        var baselineBook = context.baselineState().book;
        if (book.writtenBook == baselineBook.writtenBook && Objects.equals(book.title, baselineBook.title) && Objects.equals(book.author, baselineBook.author)
                && Objects.equals(book.generation, baselineBook.generation) && book.pages.equals(baselineBook.pages)
                && book.filteredPages.equals(baselineBook.filteredPages) && Objects.equals(book.filteredTitle, baselineBook.filteredTitle)
                && book.pageOrigins.equals(baselineBook.pageOrigins)) {
            this.restoreOriginalComponent(context.originalStack(), context.previewStack(), DataComponents.WRITTEN_BOOK_CONTENT);
            this.restoreOriginalComponent(context.originalStack(), context.previewStack(), DataComponents.WRITABLE_BOOK_CONTENT);
            return;
        }

        if (context.previewStack().is(Items.WRITTEN_BOOK)) {
            WrittenBookContent original = context.originalStack().get(DataComponents.WRITTEN_BOOK_CONTENT);
            String resolvedTitle = original != null && Objects.equals(book.title, baselineBook.title) ? book.title : this.resolveWrittenBookTitle(context);
            if (resolvedTitle.length() > WrittenBookContent.TITLE_MAX_LENGTH) {
                context.messages()
                        .add(ValidationMessage.error(ItemEditorText.str("preview.validation.book_title_length", WrittenBookContent.TITLE_MAX_LENGTH)));
                resolvedTitle = resolvedTitle.substring(0, WrittenBookContent.TITLE_MAX_LENGTH);
            }

            if (book.filteredTitle != null && book.filteredTitle.length() > WrittenBookContent.TITLE_MAX_LENGTH) {
                context.messages()
                        .add(ValidationMessage.error(ItemEditorText.str("preview.validation.book_title_length", WrittenBookContent.TITLE_MAX_LENGTH)));
                return;
            }
            List<Filterable<Component>> pages = new ArrayList<>();
            for (int index = 0; index < book.pages.size(); index++) {
                String page = book.pages.get(index);
                int origin = book.pageOrigins.get(index);
                pages.add(FilteredTextUtil.encode(page, book.filteredPages.get(index), pageAt(baselineBook.pages, origin),
                        pageAt(baselineBook.filteredPages, origin), original == null ? null : pageAt(original.pages(), origin),
                        TextComponentUtil::parseMarkup));
            }

            Integer generation = ValidationUtil.parseInt(context.state().book.generation, ItemEditorText.str("book.metadata.generation"), 0,
                    WrittenBookContent.MAX_GENERATION, context.messages());
            if (generation == null) {
                generation = 0;
            }

            context.previewStack().set(DataComponents.WRITTEN_BOOK_CONTENT,
                    new WrittenBookContent(
                            FilteredTextUtil.encode(resolvedTitle, book.filteredTitle, baselineBook.title, baselineBook.filteredTitle,
                                    original == null ? null : original.title(), value -> value),
                            context.state().book.author, generation, pages, original != null && original.resolved() && book.pages.equals(baselineBook.pages)
                                    && book.filteredPages.equals(baselineBook.filteredPages) && book.pageOrigins.equals(baselineBook.pageOrigins)));
            this.clearToPrototype(context.previewStack(), DataComponents.WRITABLE_BOOK_CONTENT);
        } else if (context.previewStack().is(Items.WRITABLE_BOOK)) {
            if (context.state().book.pages.size() > WritableBookContent.MAX_PAGES) {
                context.messages().add(ValidationMessage.error(ItemEditorText.str("preview.validation.book_pages", WritableBookContent.MAX_PAGES)));
                return;
            }

            List<Filterable<String>> pages = new ArrayList<>();
            WritableBookContent original = context.originalStack().get(DataComponents.WRITABLE_BOOK_CONTENT);
            for (int index = 0; index < book.pages.size(); index++) {
                String page = book.pages.get(index);
                if (page.length() > WritableBookContent.PAGE_EDIT_LENGTH) {
                    context.messages()
                            .add(ValidationMessage.error(ItemEditorText.str("preview.validation.book_page_length", WritableBookContent.PAGE_EDIT_LENGTH)));
                    continue;
                }
                String filtered = book.filteredPages.get(index);
                if (filtered != null && filtered.length() > WritableBookContent.PAGE_EDIT_LENGTH) {
                    context.messages()
                            .add(ValidationMessage.error(ItemEditorText.str("preview.validation.book_page_length", WritableBookContent.PAGE_EDIT_LENGTH)));
                    return;
                }
                int origin = book.pageOrigins.get(index);
                pages.add(FilteredTextUtil.encode(page, filtered, pageAt(baselineBook.pages, origin), pageAt(baselineBook.filteredPages, origin),
                        original == null ? null : pageAt(original.pages(), origin), value -> value));
            }
            context.previewStack().set(DataComponents.WRITABLE_BOOK_CONTENT, new WritableBookContent(pages));
            this.clearToPrototype(context.previewStack(), DataComponents.WRITTEN_BOOK_CONTENT);
        }
    }

    private static <T> T pageAt(List<T> pages, int index) {
        return index >= 0 && index < pages.size() ? pages.get(index) : null;
    }

    private String resolveWrittenBookTitle(ItemPreviewApplyContext context) {
        String explicitTitle = context.state().book.title.strip();
        if (!explicitTitle.isBlank()) {
            return explicitTitle;
        }

        for (String page : context.state().book.pages) {
            String plain = TextComponentUtil.parseMarkup(page).getString().strip();
            if (!plain.isBlank()) {
                return plain;
            }
        }

        String fallbackName = context.originalStack().getHoverName().getString().strip();
        if (!fallbackName.isBlank()) {
            return fallbackName;
        }

        return ItemEditorText.str("book.metadata.title_field");
    }
}
