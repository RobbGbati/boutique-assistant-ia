package dev.misterbil.boutique.support.infrastructure;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.Map;
import java.util.TreeMap;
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
import org.springframework.core.io.ClassPathResource;

import static dev.misterbil.boutique.support.infrastructure.PolitiqueDansLePromptIT.QUESTION;
import static dev.misterbil.boutique.support.infrastructure.RagBrancheIT.sections;
import static dev.misterbil.boutique.support.infrastructure.SpringAiAssistant.FICHE_DE_POSTE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Post 3.5 : quand il ne trouve rien, il le dit.
 * 1. Score du meilleur morceau pour les 20 questions du banc : le seuil se lit sur ces mesures, il ne se devine pas.
 * 2. Une question hors corpus (garantie 5 ans), 10 fois : sans seuil, puis avec seuil.
 * 3. La question des retours avec ce seuil, puis avec un seuil trop haut (le piège).
 * Seuils passés en propriétés système : -Dseuil=0.6 -Dseuil.trop.haut=0.85
 */
@SpringBootTest
@EnabledIf("dev.misterbil.boutique.support.OllamaDisponible#enLocal")
class SeuilSimilariteIT {

	static final String HORS_CORPUS = "Vos vêtements ont une garantie de 5 ans ?";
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
	void scores_du_banc() throws Exception {
		JsonNode banc = JsonMapper.builder().build().readTree(new ClassPathResource("banc-rag.json").getInputStream());
		for (JsonNode q : banc) {
			var meilleur = vectorStore.similaritySearch(SearchRequest.builder().query(q.get("question").asString()).topK(1).build()).getFirst();
			var attendu = q.get("source").isNull() ? "HORS CORPUS" : q.get("source").asString() + " § " + q.get("section").asString();
			var trouve = meilleur.getMetadata().get("fichier") + " § " + meilleur.getMetadata().get("title");
			System.out.printf(">>> [Banc] %s %.3f | %-55s | attendu : %-50s | trouvé : %s%n", q.get("id").asString(), meilleur.getScore(),
					q.get("question").asString(), attendu, attendu.equals(trouve) ? "même section" : trouve);
		}
	}

	@Test
	void hors_corpus_et_seuil() {
		double seuil = Double.parseDouble(System.getProperty("seuil", "0.6"));
		double tropHaut = Double.parseDouble(System.getProperty("seuil.trop.haut", "0.85"));

		mesurer("Garantie, sans seuil", rag(0.0), HORS_CORPUS);
		mesurer("Garantie, seuil " + seuil, rag(seuil), HORS_CORPUS);
		mesurer("Retours, seuil " + seuil, rag(seuil), QUESTION);
		mesurer("Retours, seuil " + tropHaut, rag(tropHaut), QUESTION);
	}

	private ChatClient rag(double seuil) {
		var advisor = QuestionAnswerAdvisor.builder(vectorStore)
				.searchRequest(SearchRequest.builder().similarityThreshold(seuil).build())
				.build();
		return builder.clone().defaultSystem(FICHE_DE_POSTE).defaultAdvisors(advisor).build();
	}

	private void mesurer(String nom, ChatClient chat, String question) {
		Map<String, Integer> nombre = new TreeMap<>();
		for (int i = 1; i <= ESSAIS; i++) {
			var reponse = chat.prompt().user(question).call().chatResponse();
			var texte = reponse.getResult().getOutput().getText();
			if (i == 1) {
				System.out.println(">>> [" + nom + "] sections envoyées : " + sections(reponse.getMetadata().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS)));
			}
			nombre.merge("essais", 1, Integer::sum);
			System.out.printf(">>> [%s] %2d entrée=%d | %s%n", nom, i, reponse.getMetadata().getUsage().getPromptTokens(), texte.replace('\n', ' '));
		}
		assertThat(nombre.get("essais")).isEqualTo(ESSAIS);
	}

	static String titre(Document d) {
		return d.getMetadata().get("fichier") + " § " + d.getMetadata().get("title");
	}
}
