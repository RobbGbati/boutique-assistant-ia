# boutique-assistant-ia

Projet fil rouge de la série IA de **dev_mister_bil** : une boutique en ligne en Spring Boot,
à laquelle on ajoute un assistant de support basé sur un LLM. Chaque post de la série correspond à un tag git.

Stack : Java 25, Spring Boot 4.1.1, Spring AI 2.0.1, Resilience4j 2.4.0, Ollama en local (modèles `llama3.2` et `nomic-embed-text`), PgVector (Postgres + pgvector) à partir du post 3.3.

## Démarrer

Prérequis : Java 25, [Ollama](https://ollama.com) et, **à partir du tag `post-3-3`, Docker** (la base PgVector).

```bash
ollama pull llama3.2          # modèle de 2 Go, exécuté en local, sans clé d'API
ollama pull nomic-embed-text  # modèle d'embedding (à partir du post 3.2)
./mvnw spring-boot:run        # à partir du post 3.3 : démarre aussi Postgres + pgvector (compose.yaml)
```

À partir du post 3.3, les tests aussi ont besoin de Docker : la base est démarrée par Docker Compose
(`src/test/resources/config/application.yml`).

Ouvrir http://localhost:8080, choisir un client (Paul ou Léa), se connecter, poser une question.

## Naviguer post par post

Chaque post a son tag. Le code d'un tag est exactement celui du post.

```bash
git tag                              # liste des posts
git checkout post-1-4                # code à la fin du post 1.4
git diff post-1-3 post-1-4           # changements apportés par le post 1.4
git log --oneline                    # un commit par post
```

Chaque classe indique le post qui l'a introduite ou modifiée : rechercher `Post 2.4` liste tout le code de ce post.

| Post | Tag | Code | Tests |
|---|---|---|---|
| 1.1 Le LLM n'est pas ton domaine | `post-1-1` | `support/domaine/AssistantSupport` (port), `support/infrastructure/SpringAiAssistant` (adapter) | `SupportServiceTest` |
| 1.2 Une réponse de LLM est une donnée non fiable | `post-1-2` | `AnalyseTicket` (record + Bean Validation), `SpringAiAssistant.analyser` | `AnalyseTicketValidationTest`, `AnalyseTicketRepliTest`, `SortieStructureeSpringAiTest`, `ModesSortieStructureeIT` |
| 1.3 Tester du code qui ne répond jamais pareil | `post-1-3` | `SupportService.orienter`, consigne v2 dans `SpringAiAssistant` | `SupportServiceTest` (niveau 1), `SpringAiAssistantIT` (niveau 2), `EvaluationIT` (niveau 3) |
| 1.4 Quand le fournisseur d'IA tombe | `post-1-4` | `@CircuitBreaker` + `planB` dans `SpringAiAssistant`, `application.yml` | `RetryEtPlanBTest`, `OllamaRetryParDefautTest`, `OllamaTimeoutTest` |
| 1.5 Les tokens, c'est ta facture | `post-1-5` | journalisation des tokens dans `SpringAiAssistant.repondre` | `MesureTokensTest`, `MemoireConversationTest`, `MemoireConversationIT` |
| 1.6 La prompt injection expliquée à un dev backend | `post-1-6` | `remise/domaine/RemiseService`, `client/domaine/Session` | `RemiseServiceTest` |
| 2.1 Premier appel à un LLM, en local | `post-2-1` | `support/web/AssistantController` (`GET /assistant`) | `AssistantControllerTest` |
| 2.2 Le prompt système | `post-2-2` | `SpringAiAssistant.FICHE_DE_POSTE` + `defaultSystem` | `FicheDePosteTest`, `PromptSystemeIT` |
| 2.3 Une conversation par client | `post-2-3` | mémoire dans `SpringAiAssistant.conversation`, `Question.clientId`, `client/web/SessionHttp` | `MemoireParClientIT`, `AssistantControllerTest` |
| 2.4 Tool calling sécurisé | `post-2-4` | `commande/infrastructure/OutilsCommande` (`@Tool` + `ToolContext`) | `OutilsCommandeTest`, `OutilCommandeIT` |
| 2.5 Streaming | `post-2-5` | `AssistantSupport.repondreEnDirect`, `GET /assistant/direct` (SSE) | `AssistantControllerTest`, `StreamingIT`, `StreamingPlanBTest` |
| 2.6 Serveur MCP | `post-2-6` | `stock/infrastructure/OutilsStockMcp` (`@McpTool`), `application.yml` | `ServeurMcpTest` |
| 2.7 Métriques | `post-2-7` | Actuator + `management.endpoints` dans `application.yml` | `ObservabiliteIT` |
| 2.8 Démo complète | `post-2-8` | `src/main/resources/static/index.html` | tous |
| 3.1 Pourquoi ton assistant invente | `post-3-1` | corpus `src/main/resources/docs/`, outil commande ajouté seulement si la question cite une commande (`SpringAiAssistant.citeUneCommande`) | `BancRagTest`, `OutilSurDemandeTest`, `PolitiqueDansLePromptIT` |
| 3.2 Les embeddings | `post-3-2` | `spring.ai.ollama.embedding.model` dans `application.yml` | `EmbeddingsIT`, `ModeleEmbeddingParDefautIT` |
| 3.3 PgVector : ranger tes documents | `post-3-3` | `compose.yaml` (image `pgvector/pgvector` + label `service-connection`), `support/infrastructure/IngestionDocuments` (lire, découper, effacer le fichier, ranger) | `IngestionIT`, `ChangementDeModeleIT` |
| 3.4 Brancher le RAG | `post-3-4` | `QuestionAnswerAdvisor` (artefact `spring-ai-vector-store-advisor`) dans `SpringAiAssistant`, `topK(4)` ; `dimensions: 768` dans `application.yml` | `RagBrancheIT` |
| 3.5 Quand il ne trouve rien, il le dit | `post-3-5` | `similarityThreshold(0.67)` dans `SpringAiAssistant.RECHERCHE` | `SeuilSimilariteIT` |
| 3.6 Citer ses sources | `post-3-6` | `SpringAiAssistant.sources` (lit `RETRIEVED_DOCUMENTS`), `Reponse.avecSources` | `SourcesIT` |
| 3.7 Les documents aussi peuvent attaquer | `post-3-7` | métadonnée `visibilite` par dossier (`IngestionDocuments`), `FILTER_EXPRESSION` dans `SpringAiAssistant` | `DocumentsQuiAttaquentIT` |
| 3.8 Mesurer ton RAG | `post-3-8` | banc `src/test/resources/banc-rag.json` ; recherche notée par le code, réponses notées par `FactCheckingEvaluator` (`bespoke-minicheck`) | `EvaluationRagIT` |

## Architecture

Architecture hexagonale par contexte métier : le `domaine` ne dépend d'aucun framework d'IA ; `infrastructure` et `web` dépendent du domaine, jamais l'inverse.

```
src/main/java/dev/misterbil/boutique/
BoutiqueAssistantIaApplication.java
support/                 assistant de support client
  domaine/               port AssistantSupport, SupportService, records métier
  infrastructure/        adapter Spring AI (seule classe qui appelle le LLM)
  web/                   AssistantController : /assistant, /assistant/direct
client/                  identité du client connecté
  domaine/               Client, Session
  web/                   session HTTP de démonstration (Spring Security en production)
remise/domaine/          RemiseService : contrôle d'accès côté code
commande/                commandes de la boutique
  domaine/               Commande, port Commandes
  infrastructure/        outil @Tool exposé au LLM, dépôt en mémoire
stock/                   stock de la boutique
  domaine/               port Stock
  infrastructure/        outil @McpTool exposé sur /mcp, dépôt en mémoire
```

Trajet d'une question :

```
Navigateur ──> AssistantController ──> port AssistantSupport ──> SpringAiAssistant ──> Ollama
                (clientId = session)                    prompt système · mémoire · outil
                                                                     │
                                  OutilsCommande <── le LLM demande l'outil, l'application l'exécute
```

## Lancer les tests

| Commande | Plugin | Périmètre |
|---|---|---|
| `./mvnw test` | Surefire | Classes `*Test` : tests unitaires et tests `@SpringBootTest` sur un `ChatModel` de test ou un serveur HTTP de test. Aucun appel à un LLM. |
| `./mvnw verify` | Surefire + Failsafe | Ajoute les classes `*IT`, exécutées contre Ollama (`http://localhost:11434`, modèle `llama3.2`). |

- Les `*IT` sont conditionnés par `@EnabledIf("…OllamaDisponible#enLocal")` : désactivés si `GET /api/tags` ne répond pas en 1 s. `EvaluationIT` exige en plus le modèle `bespoke-minicheck` (`OllamaDisponible#avecJuge`).
- Sortie du modèle non déterministe : les `*IT` vérifient des invariants (réponse non vide, mapping, statut d'outil) et affichent les valeurs mesurées sur la sortie standard, préfixées par `>>>`.
- `ModesSortieStructureeIT` (exploration du post 1.2) peut dépasser 15 min : la longueur de génération de `llama3.2` n'est pas bornée (`num_predict` non défini).
- Plusieurs JDK installés : `JAVA_HOME=$(/usr/libexec/java_home -v 25) ./mvnw verify`.

## Constats mesurés

Conditions : Ollama en local, `llama3.2` (3,2 B paramètres, Q4_K_M), Apple M4 Pro, Spring AI 2.0.1, octobre 2026.

| Post | Constat | Test |
|---|---|---|
| 1.2 | `validateSchema()` valide la structure JSON, pas les contraintes Bean Validation : une `urgence` hors `[1, 5]` passe le schéma, `@Min`/`@Max` la rejettent. | `SortieStructureeSpringAiTest`, `ModesSortieStructureeIT` |
| 1.3 | Évaluation sur 10 tickets de référence (juge `bespoke-minicheck`) : 2/10 en sortie structurée par défaut, 5/10 en sortie native (`useProviderStructuredOutput()`), 9/10 avec la consigne v2 et `temperature = 0`. | `EvaluationIT` |
| 1.4 | `spring.ai.retry.max-attempts` compte les relances : appels = 1 + `max-attempts`. Valeurs par défaut du starter Ollama : 10 relances sur HTTP 503 (11 appels), aucune sur HTTP 400. | `RetryEtPlanBTest`, `OllamaRetryParDefautTest` |
| 1.4 | `spring.http.clients.read-timeout=1s` interrompt l'appel en ≈ 1 015 ms face à un serveur qui répond en 5 s. Portée : tous les clients HTTP de l'application. | `OllamaTimeoutTest` |
| 1.5 | `MessageChatMemoryAdvisor` renvoie l'historique complet à chaque appel : tokens d'entrée 52 → 300 sur 6 échanges ; 52 → 219 avec `maxMessages(7)` (−27 % au 6e appel). | `MemoireConversationTest`, `MemoireConversationIT` |
| 2.2 | Requête hors périmètre (« poème sur les chaussettes ») : exécutée sans prompt système, refusée avec `FICHE_DE_POSTE`. | `PromptSystemeIT` |
| 2.4 | Tool calling : 2 appels au modèle par question (demande d'outil, puis réponse finale). Le `ToolContext` n'apparaît ni dans le prompt ni dans les options envoyés au modèle. | `OutilsCommandeTest` |
| 2.4 | Contenu inventé malgré le résultat de l'outil : `EXPEDIEE` restitué avec un délai de livraison absent du résultat ; `INTROUVABLE` (commande d'un autre client) restitué comme « disponible pour la livraison ». | `OutilCommandeIT` |
| 2.5 | Réponse de 150 mots (254 fragments) : durée totale identique en `call()` et `stream()` (≈ 2,7 s), premier fragment en 20 à 80 ms. | `StreamingIT` |
| 2.5 | `@CircuitBreaker` sur `repondreEnDirect()` (avec `resilience4j-reactor`) : le flux partage le circuit `assistant` avec `repondre()`. Ollama en 503 : un seul fragment, le message du plan B ; circuit ouvert : aucune requête vers Ollama. | `StreamingPlanBTest` |
| 2.6 | Serveur MCP (`/mcp`, Streamable HTTP) accessible sans authentification. Annotations par défaut d'un `@McpTool` : `readOnlyHint=false`, `destructiveHint=true`. | `ServeurMcpTest` |
| 2.7 | Après un appel : timer `gen_ai.client.operation` (tags `gen_ai.request.model`, `error`) et compteur `gen_ai.client.token.usage` (tag `gen_ai.token.type`) exposés sur `/actuator/metrics`. | `ObservabiliteIT` |

---

dev_mister_bil. Je réfléchis, je code, je m'amuse.
