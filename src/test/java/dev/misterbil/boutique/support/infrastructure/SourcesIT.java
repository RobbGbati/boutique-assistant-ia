package dev.misterbil.boutique.support.infrastructure;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import dev.misterbil.boutique.support.domaine.AssistantSupport;
import dev.misterbil.boutique.support.domaine.Question;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static dev.misterbil.boutique.support.infrastructure.PolitiqueDansLePromptIT.QUESTION;
import static dev.misterbil.boutique.support.infrastructure.SpringAiAssistant.FICHE_DE_POSTE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Post 3.6 : citer ses sources.
 * Le piège d'abord : on demande au modèle d'écrire lui-même sa source, 10 fois.
 * Le texte des morceaux ne contient ni le nom du fichier ni le titre de section (ils sont en métadonnées) :
 * le modèle n'a aucun moyen de les connaître. Puis la source construite par le code, à partir des documents envoyés.
 */
@SpringBootTest
@EnabledIf("dev.misterbil.boutique.support.OllamaDisponible#enLocal")
class SourcesIT {

	static final int ESSAIS = 10;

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
	void le_modele_cite_puis_le_code_cite() {
		var rag = QuestionAnswerAdvisor.builder(vectorStore)
				.searchRequest(SearchRequest.builder().similarityThreshold(0.67).build())
				.build();
		var chat = builder.clone()
				.defaultSystem(FICHE_DE_POSTE + "Termine toujours ta réponse par une ligne « Source : <nom du fichier> § <titre de la section> ».\n")
				.defaultAdvisors(rag)
				.build();

		int justes = 0;
		List<Document> envoyes = List.of();
		for (int i = 1; i <= ESSAIS; i++) {
			var reponse = chat.prompt().user(QUESTION).call().chatResponse();
			var texte = reponse.getResult().getOutput().getText();
			envoyes = reponse.getMetadata().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS);
			int debut = texte.lastIndexOf("Source");
			var citee = debut < 0 ? "(aucune)" : texte.substring(debut).replace('\n', ' ');
			boolean juste = citee.contains("politique-retours.md") && citee.contains("Articles ouverts");
			if (juste) {
				justes++;
			}
			System.out.printf(">>> [Le modèle cite] %2d %-6s | %s%n", i, juste ? "JUSTE" : "FAUSSE", citee);
		}
		System.out.println(">>> [Le modèle cite] sources justes : " + justes + "/" + ESSAIS);

		// La source par le code : les métadonnées des documents réellement envoyés au modèle
		for (Document d : envoyes) {
			System.out.printf(">>> [Le code cite] %s § %s (%.3f)%n", d.getMetadata().get("fichier"), d.getMetadata().get("title"), d.getScore());
		}
		assertThat(envoyes).isNotEmpty();
	}

	/** L'assistant de l'application, tel que le client le voit (post 3.7 compris : filtre sur les documents publics). */
	@Test
	void l_assistant_de_l_application() {
		int i = 0;
		for (String question : List.of(QUESTION, "Vos vêtements ont une garantie de 5 ans ?", "Vous avez un code promo ?", "Comment je lave ma veste en jean ?")) {
			var reponse = assistant.repondre(new Question("demo-" + i++, question));
			System.out.println(">>> [Application] " + question + "\n" + reponse.avecSources() + "\n");
		}
	}
}
