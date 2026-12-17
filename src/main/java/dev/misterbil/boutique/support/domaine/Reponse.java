package dev.misterbil.boutique.support.domaine;

import java.util.List;

/**
 * Réponse de l'assistant. {@code disponible = false} signale le plan B (post 1.4).
 * Post 3.6 : {@code sources} liste les passages envoyés au modèle (« fichier § section »).
 * Elle est remplie par le code à partir des documents trouvés, jamais recopiée du texte du modèle.
 */
public record Reponse(String texte, boolean disponible, List<String> sources) {

	public Reponse {
		sources = List.copyOf(sources);
	}

	public Reponse(String texte, boolean disponible) {
		this(texte, disponible, List.of());
	}

	public Reponse(String texte) {
		this(texte, true);
	}

	public static Reponse indisponible() {
		return new Reponse("Notre assistant est indisponible. Un conseiller te répond sous 24 h.", false);
	}

	/** Post 3.6 : le texte du modèle, puis les sources ajoutées par le code. */
	public String avecSources() {
		return texte + piedDeSources(sources);
	}

	/** Le bloc « Sources » ajouté sous la réponse ; vide s'il n'y a aucune source. Aussi envoyé en fin de flux. */
	public static String piedDeSources(List<String> sources) {
		if (sources.isEmpty()) {
			return "";
		}
		return "\n\nSources :\n- " + String.join("\n- ", sources);
	}
}
