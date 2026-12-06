/** Languages in which the footer can be displayed. */
export type FooterLanguage = 'fr' | 'en';

const EMAIL = 'support@metabolix.ca';
/** Licence text, published next to the application by the build (see vite.config.ts). */
const LICENSE_URL = `${import.meta.env.BASE_URL}LICENSE.txt`;

const TEXTS = {
  fr: {
    author: '© 2026 Metabolix',
    website: 'https://metabolix.ca',
    license: 'Licence Apache 2.0',
    licenseTitle: 'Lire la licence sous laquelle cette application est distribuée',
    tagline: 'Applications de bio-informatique pour la recherche.',
  },
  en: {
    author: '© 2026 Metabolix',
    website: 'https://metabolix.ca',
    license: 'Apache License 2.0',
    licenseTitle: 'Read the license under which this application is distributed',
    tagline: 'Bioinformatics applications for research.',
  },
} satisfies Record<FooterLanguage, Record<string, string>>;

/**
 * Discreet footer: licence at the left, then author and support email centred
 * in the remaining space.
 */
export function Footer({ language = 'fr' }: { language?: FooterLanguage }) {
  const t = TEXTS[language];
  return (
    <footer className="app-footer">
      <a
        className="footer-license"
        href={LICENSE_URL}
        target="_blank"
        rel="noopener noreferrer"
        title={t.licenseTitle}
      >
        {t.license}
      </a>
      <div className="footer-main">
        <div className="footer-author">
          <a href={t.website} target="_blank" rel="noopener noreferrer">
            {t.author}
          </a>
          <span aria-hidden="true"> · </span>
          <a href={`mailto:${EMAIL}`}>{EMAIL}</a>
        </div>
        <div className="footer-tagline">{t.tagline}</div>
      </div>
    </footer>
  );
}
