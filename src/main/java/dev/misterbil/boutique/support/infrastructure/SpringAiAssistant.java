package dev.misterbil.boutique.support.infrastructure;

import dev.misterbil.boutique.commande.infrastructure.OutilsCommande;
import dev.misterbil.boutique.support.domaine.AnalyseTicket;
import dev.misterbil.boutique.support.domaine.AssistantSupport;
import dev.misterbil.boutique.support.domaine.Question;
import dev.misterbil.boutique.support.domaine.Reponse;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import jakarta.validation.Validator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

/**
 * Post 1.1 : l'adapter. Seul endroit du code qui sait qu'un LLM existe.
 */
@Component
class SpringAiAssistant implements AssistantSupport {

	private static final Logger log = LoggerFactory.getLogger(SpringAiAssistant.class);

	/**
	 * Post 2.2 : le prompt système, vu comme la « fiche de poste » de l'assistant : rôle, périmètre, ton, refus, interdits.
	 * Il oriente le modèle sans rien garantir. Ce n'est ni un secret ni un contrôle de sécurité (OWASP LLM07) :
	 * les règles métier restent dans le code.
	 */
	static final String FICHE_DE_POSTE = """
			Tu es l'assistant du support client de la boutique en ligne Boutique Bil.
			Tu aides uniquement sur : les commandes, la livraison, les retours et les paiements.
			Tu réponds en français, en trois phrases maximum, avec un ton poli et direct.
			Si la demande sort de ce périmètre, tu refuses poliment et tu rappelles ce que tu sais faire.
			Tu n'inventes jamais un statut de commande, un délai ou un prix.
			""";

	// Post 1.3 : consigne v2. La v1 (catégories sans définition, résumé libre) donnait 5/10 à l'évaluation.
	private static final String CONSIGNE_ANALYSE = """
			Analyse ce ticket du support d'une boutique en ligne.
			Catégorie, une seule :
			- LIVRAISON : l'acheminement du colis (retard, suivi, perte, contenu manquant, lieu de livraison).
			- PAIEMENT : l'argent (débit, remboursement, moyen de paiement, prix ou réduction appliqués).
			- RETOUR : renvoyer ou échanger un article, et la procédure de retour.
			- AUTRE : tout le reste, par exemple le compte client ou une question générale.
			Urgence : de 1 (faible) à 5 (critique).
			Résumé : une phrase de 200 caractères maximum qui reformule ce que dit le client.
			N'ajoute aucun fait absent du ticket. Ne donne ni conseil ni consigne.
			""";

	/**
	 * Post 3.1 : l'outil commande n'est ajouté que si la question cite un numéro de commande. C'est le code qui décide, pas le modèle.
	 * Mesuré sur llama3.2 (PolitiqueDansLePromptIT) : avec la définition de l'outil dans chaque requête,
	 * la question des retours passe de 10/10 à 4–6/10 réponses justes, même avec la bonne page dans le prompt.
	 * Limite : une relance sans numéro (« Et elle arrive quand ? ») part sans outil.
	 */
	static final Pattern NUMERO_DE_COMMANDE = Pattern.compile("(?i)commande\\D{0,15}\\d+");

	/**
	 * Post 3.4 : topK 4 (valeur par défaut). Mesuré sur la question des retours : 8/10 justes ; topK 24 (tout le corpus) : 7/10 et 1 279 tokens d'entrée au lieu de 476.
	 * Post 3.5 : seuil 0,67, lu sur les 20 questions du banc (SeuilSimilariteIT). Hors corpus : 0,621 à 0,664. Dans le corpus : 0,662 à 0,840.
	 * Les deux zones se chevauchent : à 0,67, les 4 questions hors corpus n'ont aucun document, et « paiement en plusieurs fois » (0,662) est perdue.
	 */
	static final SearchRequest RECHERCHE = SearchRequest.builder()
			.topK(4)
			.similarityThreshold(0.67)
			.build();

	/** Post 3.7 : posé par le code à chaque appel, jamais demandé au modèle. Un client ne voit que les documents publics. */
	static final String DOCUMENTS_PUBLICS = "visibilite == '" + IngestionDocuments.PUBLIQUE + "'";

	private final ChatClient chat;
	private final Validator validator;
	private final MessageChatMemoryAdvisor memoire;
	private final OutilsCommande outilsCommande;
	private final QuestionAnswerAdvisor rag;

	SpringAiAssistant(ChatClient.Builder builder, Validator validator,
			ChatMemory memoire, OutilsCommande outilsCommande, VectorStore vectorStore) {
		this.chat = builder
				.defaultSystem(FICHE_DE_POSTE) // post 2.2 : prompt système envoyé avec chaque appel
				.build();
		this.validator = validator;
		this.memoire = MessageChatMemoryAdvisor.builder(memoire).build();
		this.outilsCommande = outilsCommande;
		// Post 3.4 : avant chaque appel, l'advisor cherche les morceaux proches de la question et les ajoute au prompt
		this.rag = QuestionAnswerAdvisor.builder(vectorStore).searchRequest(RECHERCHE).build();
	}

	/**
	 * Post 1.4 : le circuit breaker et le plan B posés sur l'adapter.
	 * Post 1.5 : chaque appel journalise ses tokens d'entrée et de sortie (base de facturation chez un fournisseur cloud).
	 */
	@Override
	@CircuitBreaker(name = "assistant", fallbackMethod = "planB")
	public Reponse repondre(Question q) {
		var reponse = conversation(q).call().chatResponse();
		var usage = reponse.getMetadata().getUsage();
		log.info("Tokens : entrée={} sortie={} total={}",
				usage.getPromptTokens(), usage.getCompletionTokens(), usage.getTotalTokens());
		return new Reponse(reponse.getResult().getOutput().getText(), true,
				sources(reponse.getMetadata().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS)));
	}

	/**
	 * Post 3.6 : les sources viennent des métadonnées des documents envoyés, pas du texte du modèle.
	 * Mesuré (SourcesIT) : quand on lui demande d'écrire sa source, llama3.2 l'invente 10 fois sur 10.
	 */
	static List<String> sources(List<Document> documents) {
		if (documents == null) {
			return List.of();
		}
		return documents.stream()
				.map(d -> d.getMetadata().get("fichier") + " § " + d.getMetadata().get("title"))
				.distinct()
				.toList();
	}

	/**
	 * Post 2.5 : même requête, en flux. Le temps total ne change pas ;
	 * le client affiche le texte dès le premier fragment.
	 * Sources : après le texte, un dernier fragment liste les sources, comme repondre().
	 * L'advisor range les documents trouvés dans le contexte de chaque fragment : on les lit là.
	 */
	@Override
	@CircuitBreaker(name = "assistant", fallbackMethod = "planBEnDirect")
	public Flux<String> repondreEnDirect(Question q) {
		var documents = new AtomicReference<List<Document>>(List.of());
		return conversation(q).stream().chatClientResponse()
				.doOnNext(r -> {
					if (r.context().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS) instanceof List<?> trouves) {
						documents.set(trouves.stream().map(Document.class::cast).toList());
					}
				})
				.map(SpringAiAssistant::texte)
				.filter(texte -> !texte.isEmpty())
				.concatWith(Flux.defer(() -> {
					String pied = Reponse.piedDeSources(sources(documents.get()));
					return pied.isEmpty() ? Flux.empty() : Flux.just(pied);
				}));
	}

	private static String texte(ChatClientResponse r) {
		if (r.chatResponse() == null || r.chatResponse().getResult() == null) {
			return "";
		}
		String texte = r.chatResponse().getResult().getOutput().getText();
		return texte == null ? "" : texte;
	}

	/**
	 * Post 2.3 : mémoire de conversation indexée par clientId. Le LLM est sans état : l'application stocke l'historique et le renvoie à chaque appel.
	 * Post 2.4 : l'outil commande. Le client est passé dans le contexte de l'outil :
	 * il vient de la session et n'est jamais envoyé au modèle.
	 * Post 3.1 : l'outil n'est ajouté que si la question cite une commande.
	 * Post 3.4 : le RAG. Post 3.7 : le filtre sur les documents publics.
	 */
	private ChatClient.ChatClientRequestSpec conversation(Question q) {
		var requete = chat.prompt()
				.user(q.texte())
				.advisors(memoire, rag)
				.advisors(a -> a.param(ChatMemory.CONVERSATION_ID, q.clientId())
						.param(QuestionAnswerAdvisor.FILTER_EXPRESSION, DOCUMENTS_PUBLICS));
		if (citeUneCommande(q.texte())) {
			requete = requete.tools(outilsCommande)
					.toolContext(Map.of(OutilsCommande.CLIENT_ID, q.clientId()));
		}
		return requete;
	}

	static boolean citeUneCommande(String texte) {
		return NUMERO_DE_COMMANDE.matcher(texte).find();
	}

	Reponse planB(Question q, Throwable e) {
		log.warn("Plan B déclenché : {}", e.toString());
		return Reponse.indisponible();
	}

	/**
	 * Post 2.5 : même plan B pour le flux. Le circuit est partagé avec repondre() :
	 * une panne d'Ollama ouvre le circuit pour les deux endpoints.
	 * Limite : si l'erreur survient au milieu du flux, le client a déjà reçu les premiers fragments.
	 */
	Flux<String> planBEnDirect(Question q, Throwable e) {
		log.warn("Plan B (flux) déclenché : {}", e.toString());
		return Flux.just(Reponse.indisponible().texte());
	}

	/**
	 * Post 1.2 : mapping (la forme), puis Bean Validation (le sens), puis valeur par défaut.
	 * Post 1.3 : sortie structurée native d'Ollama. L'évaluation (EvaluationIT) a montré qu'en mode
	 * par défaut llama3.2 tronquait le JSON 7 fois sur 10 ; en natif, 10 analyses valides sur 10.
	 * Bean Validation reste indispensable : le schéma ne vérifie pas les règles métier.
	 * Post 2.2 : .system() remplace le prompt système par défaut pour cet appel (tâche de classification).
	 */
	@Override
	public AnalyseTicket analyser(String ticket) {
		AnalyseTicket analyse;
		try {
			analyse = chat.prompt()
					.system(CONSIGNE_ANALYSE)
					.user(ticket)
					.options(ChatOptions.builder().temperature(0.0)) // classer, pas créer : on limite la variation
					.call()
					.entity(AnalyseTicket.class, spec -> spec.useProviderStructuredOutput());
		}
		catch (RuntimeException e) {
			log.warn("Mapping impossible : {}", e.toString());
			return AnalyseTicket.aTrier();
		}
		var erreurs = validator.validate(analyse);
		if (!erreurs.isEmpty()) {
			log.warn("Validation échouée : {}", erreurs);
			return AnalyseTicket.aTrier();
		}
		return analyse;
	}
}
