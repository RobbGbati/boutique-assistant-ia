package dev.misterbil.boutique.support.infrastructure;

import dev.misterbil.boutique.support.domaine.AssistantSupport;
import dev.misterbil.boutique.support.domaine.Question;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.evaluation.FactCheckingEvaluator;
import org.springframework.ai.chat.evaluation.RelevancyEvaluator;
import org.springframework.ai.document.Document;
import org.springframework.ai.evaluation.EvaluationRequest;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

import static dev.misterbil.boutique.support.infrastructure.SpringAiAssistant.FICHE_DE_POSTE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Post 3.8 : mesurer le RAG.
 * Les 20 questions du banc, sans RAG puis avec l'assistant de l'application, notées par des LLM juges.
 * Les juges se trompent aussi : chaque réponse est affichée à côté de la réponse attendue, pour être relue à la main.
 */
@SpringBootTest
@EnabledIf("dev.misterbil.boutique.support.OllamaDisponible#avecJuge")
class EvaluationRagIT {

	record Cas(String id, String question, String attendu, String source, String section) {
	}

	@Autowired
	ChatClient.Builder builder;

	@Autowired
	VectorStore vectorStore;

	@Autowired
	IngestionDocuments ingestion;

	@Autowired
	AssistantSupport assistant;

	@BeforeEach
	void documentsRanges() throws Exception {
		ingestion.ingerer();
	}

	@Test
	void le_banc_sans_rag_puis_avec() throws Exception {
		var sansRag = builder.clone().defaultSystem(FICHE_DE_POSTE).build();
		var banc = banc();

		noter("Sans RAG", banc, q -> sansRag.prompt().user(q).call().content());
		noter("Avec RAG", banc, q -> {
			var reponse = assistant.repondre(new Question("banc-" + UUID.randomUUID(), q)); // session neuve : aucune mémoire
			assertThat(reponse.disponible()).isTrue();
			return reponse.texte();
		});
	}

	/** Niveau 1, sans LLM : la bonne section est-elle parmi les morceaux envoyés au modèle ? Hors corpus : rien ne doit être envoyé. */
	@Test
	void la_recherche_notee_par_le_code() throws Exception {
		int trouvees = 0;
		int vides = 0;
		for (Cas cas : banc()) {
			var sections = SpringAiAssistant.sources(vectorStore.similaritySearch(SearchRequest.from(SpringAiAssistant.RECHERCHE)
					.query(cas.question())
					.filterExpression(SpringAiAssistant.DOCUMENTS_PUBLICS)
					.build()));
			boolean ok = cas.source() == null ? sections.isEmpty() : sections.contains(cas.source() + " § " + cas.section());
			if (ok && cas.source() == null) {
				vides++;
			}
			else if (ok) {
				trouvees++;
			}
			System.out.printf(">>> [Recherche] %s %s | %s%n", cas.id(), ok ? "OK  " : "RATÉ", sections);
		}
		System.out.println(">>> [Recherche] bonne section trouvée : " + trouvees + "/16, hors corpus sans document : " + vides + "/4");
		// Mesuré : 14. Le seuil 0,67 perd P04 (aucun morceau) et R06 (un seul morceau, pas le bon)
		assertThat(trouvees).isGreaterThanOrEqualTo(14);
		assertThat(vides).isEqualTo(4);
	}

	/** Test témoin : un juge doit accepter la réponse attendue recopiée mot pour mot, et refuser la réponse d'une autre question. */
	@Test
	void les_juges_passent_le_test_temoin() throws Exception {
		var banc = banc().stream().filter(cas -> cas.source() != null).toList();
		int[] accepte = new int[2];
		int[] refuse = new int[2];
		for (int i = 0; i < banc.size(); i++) {
			var cas = banc.get(i);
			var autre = banc.get((i + 1) % banc.size());
			boolean[] juste = juger(cas, cas.attendu());
			boolean[] fausse = juger(cas, autre.attendu());
			for (int juge = 0; juge < 2; juge++) {
				accepte[juge] += juste[juge] ? 1 : 0;
				refuse[juge] += fausse[juge] ? 0 : 1;
			}
		}
		System.out.printf(">>> [Témoin] llama3.2 : bonnes réponses acceptées %d/16, mauvaises refusées %d/16%n", accepte[0], refuse[0]);
		System.out.printf(">>> [Témoin] bespoke-minicheck : bonnes réponses acceptées %d/16, mauvaises refusées %d/16%n", accepte[1], refuse[1]);
		assertThat(accepte[1]).isGreaterThan(accepte[0]);
	}

	private void noter(String nom, List<Cas> banc, UnaryOperator<String> assistant) {
		int[] oui = new int[2];
		for (Cas cas : banc) {
			String reponse = assistant.apply(cas.question());
			boolean[] notes = juger(cas, reponse);
			oui[0] += notes[0] ? 1 : 0;
			oui[1] += notes[1] ? 1 : 0;
			System.out.printf(">>> [%s] %s llama3.2=%s minicheck=%s%n      Q : %s%n      A : %s%n      R : %s%n",
					nom, cas.id(), notes[0], notes[1], cas.question(), cas.attendu(), reponse.replace('\n', ' '));
		}
		System.out.printf(">>> [%s] TOTAL llama3.2=%d minicheck=%d sur %d%n", nom, oui[0], oui[1], banc.size());
	}

	/** Deux juges de Spring AI, sur la même base : la réponse attendue écrite à la main. Ils ne comptent que la réponse exacte « yes ». */
	private boolean[] juger(Cas cas, String reponse) {
		var pertinence = new RelevancyEvaluator(builder.clone()
				.defaultOptions(OllamaChatOptions.builder().model("llama3.2").temperature(0.0)));
		var faits = FactCheckingEvaluator.forBespokeMinicheck(builder.clone()
				.defaultOptions(OllamaChatOptions.builder().model("bespoke-minicheck").numPredict(2).temperature(0.0)));
		return new boolean[] {
				pertinence.evaluate(new EvaluationRequest(cas.question(), List.of(new Document(cas.attendu())), reponse)).isPass(),
				// minicheck ne reçoit pas la question : on la met dans le document, sinon « Non. » ne veut rien dire
				faits.evaluate(new EvaluationRequest(List.of(new Document(cas.question() + " " + cas.attendu())), reponse)).isPass(),
		};
	}

	private static List<Cas> banc() throws Exception {
		try (var json = new ClassPathResource("banc-rag.json").getInputStream()) {
			return List.of(JsonMapper.builder().build().readValue(json, Cas[].class));
		}
	}
}
