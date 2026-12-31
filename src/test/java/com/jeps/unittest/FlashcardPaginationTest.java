package com.jeps.unittest;

import com.jeps.modules.flashcard.controller.FlashcardController;
import com.jeps.modules.flashcard.dto.FlashcardDeckDto;
import com.jeps.modules.flashcard.service.FlashcardService;
import com.jeps.modules.manager.flashcards.controller.ManagerFlashcardController;
import com.jeps.modules.manager.flashcards.model.ManagerFlashcardDeck;
import com.jeps.modules.manager.flashcards.service.ManagerFlashcardService;
import org.junit.jupiter.api.Test;
import org.springframework.ui.ExtendedModelMap;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class FlashcardPaginationTest {
    @Test
    void tabsUseSeparatePagesAndPreserveFilters() {
        var service = mock(FlashcardService.class);
        var controller = new FlashcardController(service, null, null);
        var model = new ExtendedModelMap();
        when(service.getSystemFlashcardDecks("a & b", "N5", null))
                .thenReturn(Collections.nCopies(11, new FlashcardDeckDto()));
        when(service.getUserFlashcardDecks("a & b", "N5", null))
                .thenReturn(Collections.nCopies(12, new FlashcardDeckDto()));
        controller.list("a & b", "N5", "user", Integer.MAX_VALUE, null, model);
        assertThat((List<?>) model.get("userDecks")).hasSize(2);
        assertThat((List<?>) model.get("systemDecks")).hasSize(10);
        assertThat(model.get("totalUserDecks")).isEqualTo(12);
        assertThat(model.get("pageUrl").toString()).contains("keyword=a%20%26%20b", "level=N5", "tab=user");
        controller.list("a & b", "N5", "system", 1, null, model);
        assertThat((List<?>) model.get("systemDecks")).hasSize(1);
        assertThat((List<?>) model.get("userDecks")).hasSize(10);
        assertThat(model.get("totalSystemDecks")).isEqualTo(11);
    }

    @Test
    void managerCountsAllDecksAndCards() {
        var service = mock(ManagerFlashcardService.class);
        var model = new ExtendedModelMap();
        var deck = new ManagerFlashcardDeck(1L, 5L, "Deck", "N5", 21L, true, 2, "MANAGER", "Minh");
        when(service.findFlashcardDecks()).thenReturn(Collections.nCopies(11, deck));
        new ManagerFlashcardController(service, null).list(99, model);
        assertThat((List<?>) model.get("flashcardSets")).hasSize(1);
        assertThat(model.get("flashcardSetCount")).isEqualTo(11);
        assertThat(model.get("flashcardCount")).isEqualTo(22);
    }
}
