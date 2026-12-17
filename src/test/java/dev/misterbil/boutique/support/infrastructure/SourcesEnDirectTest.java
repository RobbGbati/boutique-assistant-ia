package dev.misterbil.boutique.support.infrastructure;

import dev.misterbil.boutique.commande.infrastructure.OutilsCommande;
import dev.misterbil.boutique.support.domaine.Question;
import jakarta.validation.Validation;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * La page de démo lit la réponse en flux : les sources arrivent en dernier fragment, ajoutées par le code.
 */
class SourcesEnDirectTest {

	private static final ChatModel MODELE = new ChatModel() {

		@Override
		public ChatResponse call(Prompt prompt) {
			throw new UnsupportedOperationException();
		}

		@Override
		public Flux<ChatResponse> stream(Prompt prompt) {
			return Flux.just("Oui, ", "sous 30 jours.").map(t -> new ChatResponse(List.of(new Generation(new AssistantMessage(t)))));
		}
	};

	@Test
	void le_flux_finit_par_les_sources() {
		var vectorStore = mock(VectorStore.class);
		when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(
				new Document("…", Map.of("fichier", "politique-retours.md", "title", "Articles ouverts")),
				new Document("…", Map.of("fichier", "politique-retours.md", "title", "Délai de retour"))));

		var fragments = assistant(vectorStore).repondreEnDirect(new Question("paul", "Je peux renvoyer un article ouvert ?"))
				.collectList().block();

		assertThat(fragments).containsExactly("Oui, ", "sous 30 jours.",
				"\n\nSources :\n- politique-retours.md § Articles ouverts\n- politique-retours.md § Délai de retour");
	}

	@Test
	void sans_document_le_flux_n_ajoute_rien() {
		var fragments = assistant(mock(VectorStore.class)).repondreEnDirect(new Question("paul", "Bonjour"))
				.collectList().block();

		assertThat(fragments).containsExactly("Oui, ", "sous 30 jours.");
	}

	private static SpringAiAssistant assistant(VectorStore vectorStore) {
		return new SpringAiAssistant(ChatClient.builder(MODELE), Validation.buildDefaultValidatorFactory().getValidator(),
				MessageWindowChatMemory.builder().build(), new OutilsCommande(numero -> Optional.empty()), vectorStore);
	}
}
