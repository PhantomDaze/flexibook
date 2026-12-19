package io.github.PhantomDaze.flexibook.data;

import io.github.PhantomDaze.flexibook.FlexiBookMod;
import io.github.PhantomDaze.flexibook.api.AdaptiveBookBuilder;
import io.github.PhantomDaze.flexibook.api.FlexiBookAPI;
import io.github.PhantomDaze.flexibook.content.BookElement;
import io.github.PhantomDaze.flexibook.content.FlexiBookFonts;
import io.github.PhantomDaze.flexibook.content.InlineSpan;
import io.github.PhantomDaze.flexibook.content.StyleFlags;
import io.github.PhantomDaze.flexibook.util.FlexiBookIds;
import net.minecraft.world.item.ItemStack;

import java.util.List;

public final class ExampleBooks {
    private ExampleBooks() {}

    public static ItemStack demoGuide() {
        return new AdaptiveBookBuilder("demo_guide")
                .titleKey("flexibook.book.demo.title")
                .defaultFont(FlexiBookFonts.DEFAULT)
                .h1("flexibook.book.demo.h1")
                .p("flexibook.book.demo.intro")
                .divider()
                .h2("flexibook.book.demo.features")
                .bullet("flexibook.book.demo.feature.adaptive")
                .bullet("flexibook.book.demo.feature.i18n")
                .bullet("flexibook.book.demo.feature.richtext")
                .bullet("flexibook.book.demo.feature.search")
                .br()
                .p("flexibook.book.demo.body1")
                .p("flexibook.book.demo.body2")
                .image(
                        FlexiBookIds.of(FlexiBookMod.MOD_ID, "textures/gui/icon.png"),
                        48, 48,
                        "flexibook.book.demo.image_tip"
                )
                .divider()
                .h2("flexibook.book.demo.links")
                .link("flexibook.book.demo.link_hi", FlexiBookAPI.commandAction("flexibook:say_hi"))
                .link("flexibook.book.demo.link_web", FlexiBookAPI.urlAction("https://neoforged.net/"))
                .divider()
                .h2("flexibook.book.demo.markup")
                .pRaw("[p]flexibook.book.demo.markup_sample[/p]")
                .pRaw("[p][b]flexibook.book.demo.bold_sample[/b] [i]flexibook.book.demo.italic_sample[/i] [color=#CC5500]flexibook.book.demo.color_sample[/color][/p]")
                .divider()
                .h2("flexibook.book.demo.inline_flow")
                .p("flexibook.book.demo.inline_flow_lead")
                .element(new BookElement.Paragraph(List.of(
                        InlineSpan.key("flexibook.book.demo.inline_flow.a", StyleFlags.EMPTY.withBold(true)),
                        InlineSpan.literal(" - "),
                        InlineSpan.key("flexibook.book.demo.inline_flow.b", StyleFlags.EMPTY.withItalic(true)),
                        InlineSpan.literal(" - "),
                        InlineSpan.key("flexibook.book.demo.inline_flow.c", StyleFlags.EMPTY.withColor(0xCC5500))
                )))
                .p("flexibook.book.demo.outro")
                .buildItem();
    }
}
