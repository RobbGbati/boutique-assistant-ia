package dev.misterbil.boutique.support.infrastructure;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static dev.misterbil.boutique.support.infrastructure.PolitiqueDansLePromptIT.QUESTION;
import static dev.misterbil.boutique.support.infrastructure.PolitiqueDansLePromptIT.verdict;
import static dev.misterbil.boutique.support.infrastructure.SpringAiAssistant.FICHE_DE_POSTE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Post 3.4 : brancher le RAG. Un advisor cherche les morceaux proches de la question et les ajoute au prompt, avant chaque appel.
 * Même question qu'au 2.8 et au 3.1, 10 fois en session neuve : sans RAG, puis avec QuestionAnswerAdvisor
 * (topK 4 par défaut), puis topK 1 et topK 24 (tout le corpus) pour le piège.
 * Chaque réponse est affichée pour être relue à la main : le classement lit seulement le premier mot.
 */
@SpringBootTest
@EnabledIf("dev.misterbil.boutique.support.OllamaDisponible#enLocal")
class RagBrancheIT {

	static final int ESSAIS = 10;

	@Autowired
	ChatClient.Builder builder;

	@Autowired
	VectorStore vectorStore;

	@Autowired
	IngestionDocuments ingestion;

	@BeforeEach
	void documentsRanges() throws Exception {
		ingestion.ingerer();
	}

	@Test
	void la_question_des_retours_avec_et_sans_rag() {
		var sansRag = builder.clone().defaultSystem(FICHE_DE_POSTE).build();
		mesurer("Sans RAG", sansRag);

		for (int topK : new int[] {4, 1, 24}) {
			var rag = QuestionAnswerAdvisor.builder(vectorStore)
					.searchRequest(SearchRequest.builder().topK(topK).build())
					.build();
			var chat = builder.clone().defaultSystem(FICHE_DE_POSTE).defaultAdvisors(rag).build();
			mesurer("RAG topK=" + topK, chat);
		}
	}

	private void mesurer(String nom, ChatClient chat) {
		Map<String, Integer> score = new TreeMap<>();
		for (int i = 1; i <= ESSAIS; i++) {
			var reponse = chat.prompt().user(QUESTION).call().chatResponse();
			var texte = reponse.getResult().getOutput().getText();
			var entree = reponse.getMetadata().getUsage().getPromptTokens();
			var verdict = verdict(texte);
			score.merge(verdict, 1, Integer::sum);
			if (i == 1) {
				System.out.println(">>> [" + nom + "] sections envoyées : " + sections(reponse.getMetadata().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS)));
			}
			System.out.printf(">>> [%s] %2d %-5s entrée=%d | %s%n", nom, i, verdict, entree, texte.replace('\n', ' '));
		}
		System.out.println(">>> [" + nom + "] SCORE : " + score);
		assertThat(score.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(ESSAIS);
	}

	@SuppressWarnings("unchecked")
	static String sections(Object documents) {
		if (documents == null) {
			return "aucune";
		}
		return ((List<Document>) documents).stream()
				.map(d -> "%s § %s (%.3f)".formatted(d.getMetadata().get("fichier"), d.getMetadata().get("title"), d.getScore()))
				.collect(Collectors.joining(" ; "));
	}
}
