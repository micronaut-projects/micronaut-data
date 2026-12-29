var BUILD_MAVEN = "maven";
var BUILD_GRADLE = "gradle";
var BUILD_GRADLE_GROOVY = "gradle-groovy";
var BUILD_GRADLE_KOTLIN = "gradle-kotlin";
var BUILD_PYRONAUT = "pyronaut";
var BUILD_NPM = "npm";
var LANG_JAVA = "java";
var LANG_GROOVY = "groovy";
var LANG_KOTLIN = "kotlin";
var LANG_SCALA = "scala";
var LANG_PYTHON = "python";
var LANG_TYPESCRIPT = "typescript";
var CONFIG_YAML = "yaml";
var CONFIG_TOML = "toml";
var CONFIG_HOCON = "hocon";
var CONFIG_JSON = "json-config";
var CONFIG_PROPERTIES = "properties";
var CONFIG_GROOVY = "groovy-config";
var MICRONAUT_SUPPORTED_BUILDS = [BUILD_GRADLE, BUILD_GRADLE_GROOVY, BUILD_GRADLE_KOTLIN, BUILD_MAVEN, BUILD_PYRONAUT, BUILD_NPM];
// JVM builds: selecting one of them while the preferred language has a build of its own switches the language back to Java
var MICRONAUT_JVM_BUILDS = [BUILD_GRADLE, BUILD_GRADLE_GROOVY, BUILD_GRADLE_KOTLIN, BUILD_MAVEN];
var MICRONAUT_SUPPORTED_LANGS = [LANG_JAVA, LANG_GROOVY, LANG_KOTLIN, LANG_SCALA, LANG_PYTHON, LANG_TYPESCRIPT];
var MICRONAUT_SUPPORTED_CONFIG_LANGS = [CONFIG_YAML, CONFIG_TOML, CONFIG_HOCON, CONFIG_PROPERTIES, CONFIG_GROOVY, CONFIG_JSON];
var DEFAULT_SUPPORTED_LANG = LANG_JAVA;
var DEFAULT_BUILD = BUILD_GRADLE;
var DEFAULT_CONFIG = CONFIG_YAML;
var LOCALSTORAGE_KEY_LANG = "preferred-micronaut-language";
var LOCALSTORAGE_KEY_BUILD = "preferred-micronaut-build";
var LOCALSTORAGE_KEY_CONFIG = "preferred-micronaut-config";

function addCopyToClipboardButtons() {
    var elements = document.getElementsByClassName("multi-language-sample");
    console.log("multi-language-sample blocks" + elements.length);
    for (var y = 0; y < elements.length; y++) {
        elements[y].appendChild(createCopyToClipboardElement());
    }
}

function postProcessCodeBlocks() {
    // Assumptions:
    //  1) All siblings that are marked with class="multi-language-sample" should be grouped
    //  2) Only one language can be selected per domain (to allow selection to persist across all docs pages)
    //  3) There is exactly 1 small set of languages to choose from. This does not allow for multiple language preferences. For example, users cannot prefer both Kotlin and ZSH.
    //  4) Only 1 sample of each language can exist in the same collection.


    // The build tools of the languages that are not built with Gradle or Maven. A guide shows the dependencies of an
    // npm project only where it is asked to, and the build of TypeScript is left as it is otherwise.
    var languageBuilds = {};
    languageBuilds[LANG_PYTHON] = BUILD_PYRONAUT;
    if (document.querySelector('.multi-language-sample code[data-lang="' + BUILD_NPM + '"]') !== null) {
        languageBuilds[LANG_TYPESCRIPT] = BUILD_NPM;
    }

    var preferredLanguage = initPreferredLanguage();
    var preferredBuild = reconcilePreferredBuild(preferredLanguage, initPreferredBuild());
    var preferredConfig = initPreferredConfig();

    function isBuild(optionId) {
        return MICRONAUT_SUPPORTED_BUILDS.indexOf(optionId) > -1
    }
    function isLang(optionId) {
        return MICRONAUT_SUPPORTED_LANGS.indexOf(optionId) > -1
    }
    function isConfig(optionId) {
        return MICRONAUT_SUPPORTED_CONFIG_LANGS.indexOf(optionId) > -1
    }

    // Ensure preferred Language is valid, defaulting to JAVA
    function initPreferredLanguage() {
        var lang = window.localStorage.getItem(LOCALSTORAGE_KEY_LANG);
        if (MICRONAUT_SUPPORTED_LANGS.indexOf(lang) === -1) {
            window.localStorage.setItem(LOCALSTORAGE_KEY_LANG, DEFAULT_SUPPORTED_LANG);
            lang = DEFAULT_SUPPORTED_LANG;
        }
        return lang;
    }

    // Ensure preferred build is valid, defaulting to GRADLE
    function initPreferredBuild() {
        var build = window.localStorage.getItem(LOCALSTORAGE_KEY_BUILD);
        if (MICRONAUT_SUPPORTED_BUILDS.indexOf(build) === -1) {
            window.localStorage.setItem(LOCALSTORAGE_KEY_BUILD, DEFAULT_BUILD);
            build = DEFAULT_BUILD;
        }
        return build;
    }

    // A persisted build which doesn't match the persisted language is corrected
    function reconcilePreferredBuild(lang, build) {
        var matching = buildOfLanguage(lang, build);
        if (matching !== build) {
            window.localStorage.setItem(LOCALSTORAGE_KEY_BUILD, matching);
        }
        return matching;
    }

    // The build tool of the language, or for a JVM language the build given if it is one of the JVM
    function buildOfLanguage(lang, build) {
        return languageBuilds[lang] || (MICRONAUT_JVM_BUILDS.indexOf(build) > -1 ? build : DEFAULT_BUILD);
    }

    // The language a build tool is for: the preferred one, unless one of the two is tied to another
    function languageOfBuild(build, lang) {
        for (var candidate in languageBuilds) {
            if (languageBuilds[candidate] === build) {
                return candidate;
            }
        }
        return languageBuilds[lang] ? DEFAULT_SUPPORTED_LANG : lang;
    }

    // Ensure preferred config language is valid, defaulting to YAML
    function initPreferredConfig() {
        var lang = window.localStorage.getItem(LOCALSTORAGE_KEY_CONFIG);
        if (MICRONAUT_SUPPORTED_CONFIG_LANGS.indexOf(lang) === -1) {
            window.localStorage.setItem(LOCALSTORAGE_KEY_CONFIG, DEFAULT_CONFIG);
            lang = DEFAULT_CONFIG;
        }
        return lang;
    }

    // This makes the dash separated sub-langs display better
    function makeTitleForSnippetSelector(string) {
        if (CONFIG_GROOVY === string) {
            return "Groovy";
        }
        if (CONFIG_JSON === string) {
            return "JSON";
        }
        if (LANG_TYPESCRIPT === string) {
            return "TypeScript";
        }
        if (BUILD_NPM === string) {
            return "npm";
        }
        var langSlices = string.split("-");
        var title = capitalizeWord(langSlices[0]);
        if(langSlices.length == 2) {
            title += " (" + capitalizeWord(langSlices[1]) + ")";
        }
        return title;
    }

    function capitalizeWord(string) {
        if (typeof string !== 'string') return '';
        return string.charAt(0).toUpperCase() + string.slice(1);
    }

    function ensureAtLeastOneCodeBlockIsVisible(collectionOfSampleElements) {
        if (collectionOfSampleElements.length > 0 && collectionOfSampleElements.every(a => a.classList.contains("hidden"))) {
            const firstElement = collectionOfSampleElements[0];
            console.info("No code snippet in default preferred language, showing first", firstElement)
            firstElement.classList.remove("hidden")
        }
    }

    function processSampleEl(sampleEl, prefLangId, prefBuildId, prefConfigId) {
        var codeEl = sampleEl.querySelector("code[data-lang]");
        if (codeEl != null) {
            sampleEl.setAttribute("data-lang", codeEl.getAttribute("data-lang"));
            if (codeEl.getAttribute("data-lang") !== prefLangId && codeEl.getAttribute("data-lang") !== prefBuildId && codeEl.getAttribute("data-lang") !== prefConfigId) {
                sampleEl.classList.add("hidden");
            } else {
                sampleEl.classList.remove("hidden");
            }
            // This block corrects highlighting issues with our dash-separated languages (like gradle-groovy and gradle-kotlin)
            if(codeEl.classList.contains("language-" + BUILD_GRADLE_GROOVY) || codeEl.classList.contains("language-" + BUILD_GRADLE_KOTLIN)) {
                codeEl.classList.remove('language-' + BUILD_GRADLE_GROOVY);
                codeEl.classList.remove('language-' + BUILD_GRADLE_KOTLIN);
                codeEl.classList.add('language-' + BUILD_GRADLE);
                hljs.highlightBlock(codeEl);
            }
            // This block corrects highlighting issues for Maven, which isn't supported by hljs as maven but as XML
            if(codeEl.classList.contains("language-" + BUILD_MAVEN)) {
                codeEl.classList.remove('language-' + BUILD_MAVEN);
                codeEl.classList.add('language-xml');
                hljs.highlightBlock(codeEl);
            }
            // This block corrects highlighting issues for HOCON, which isn't supported by hljs
            if(codeEl.classList.contains("language-" + CONFIG_HOCON)) {
                codeEl.classList.remove('language-' + CONFIG_HOCON);
                codeEl.classList.add('language-json');
                hljs.highlightBlock(codeEl);
            }
            // This block corrects highlighting issues for Groovy config, which isn't supported by hljs
            if(codeEl.classList.contains("language-" + CONFIG_GROOVY)) {
                codeEl.classList.remove('language-' + CONFIG_GROOVY);
                codeEl.classList.add('language-groovy');
                hljs.highlightBlock(codeEl);
            }
            // This block corrects highlighting issues for Json config, which isn't supported by hljs
            if(codeEl.classList.contains("language-" + CONFIG_JSON)) {
                codeEl.classList.remove('language-' + CONFIG_JSON);
                codeEl.classList.add('language-json');
                hljs.highlightBlock(codeEl);
            }
        }
    }

    function switchSampleLanguage(languageId, buildId, configId) {

        // First make sure all the code sample sections are created
        ensureMultiLanguageSampleSectionsHydrated(languageId, buildId, configId);

        [].slice.call(document.querySelectorAll(".multi-language-selector .language-option")).forEach(function (optionEl) {
            if (optionEl.getAttribute("data-lang") === languageId || optionEl.getAttribute("data-lang") === buildId || optionEl.getAttribute("data-lang") === configId ) {
                optionEl.classList.add("selected");
            } else {
                optionEl.classList.remove("selected");
            }
        });

        [].slice.call(document.querySelectorAll(".multi-language-text")).forEach(function (el) {
            if (!el.classList.contains("lang-" + languageId) && !el.classList.contains("lang-" + buildId) && !el.classList.contains("lang-" + configId)) {
                el.classList.add("hidden");
            } else {
                el.classList.remove("hidden");
            }
        });

        showTextOfLanguage(languageId);
    }

    // Text marked for some languages, with a role such as [.lang-typescript], is shown to the readers of those alone.
    // Where the page has no sample to select any of them with, a reader could not get to it, and it stays. A sample
    // within such text does not count: it is hidden with the text, and could not show it again.
    function showTextOfLanguage(languageId) {
        var selectable = [].slice.call(document.querySelectorAll(".multi-language-selector .language-option")).filter(function (optionEl) {
            for (var el = optionEl.parentElement; el != null; el = el.parentElement) {
                if (languagesOfText(el).length > 0) {
                    return false;
                }
            }
            return true;
        }).map(function (optionEl) {
            return optionEl.getAttribute("data-lang");
        });
        // The language chosen in another guide may be one this page has no sample of: the samples then show their
        // first language, and the text goes with them.
        if (selectable.indexOf(languageId) === -1) {
            languageId = selectable.filter(function (lang) {
                return MICRONAUT_SUPPORTED_LANGS.indexOf(lang) > -1;
            })[0] || languageId;
        }
        [].slice.call(document.querySelectorAll("[class*='lang-']")).forEach(function (el) {
            var languages = languagesOfText(el);
            if (languages.length === 0 || el.classList.contains("multi-language-text")) {
                return;
            }
            var reachable = languages.some(function (lang) {
                return selectable.indexOf(lang) > -1;
            });
            if (reachable && languages.indexOf(languageId) === -1) {
                el.classList.add("hidden");
            } else {
                el.classList.remove("hidden");
            }
        });
    }

    function languagesOfText(el) {
        return MICRONAUT_SUPPORTED_LANGS.filter(function (lang) {
            return el.classList.contains("lang-" + lang);
        });
    }

    function ensureMultiLanguageSampleSectionsHydrated(languageId, buildId, configId) {
        var multiLanguageSampleElements = [].slice.call(document.querySelectorAll(".multi-language-sample"));
        // Array of Arrays, each top-level array representing a single collection of samples
        var multiLanguageSets = [];
        for (var i = 0; i < multiLanguageSampleElements.length; i++) {
            var currentCollection = [multiLanguageSampleElements[i]];
            var currentSampleElement = multiLanguageSampleElements[i];
            processSampleEl(currentSampleElement, languageId, buildId, configId);
            while (currentSampleElement.nextElementSibling != null && currentSampleElement.nextElementSibling.classList.contains("multi-language-sample")) {
                currentCollection.push(currentSampleElement.nextElementSibling);
                currentSampleElement = currentSampleElement.nextElementSibling;
                processSampleEl(currentSampleElement, languageId, buildId, configId);
                i++;
            }
            ensureAtLeastOneCodeBlockIsVisible(currentCollection);
            multiLanguageSets.push(currentCollection);
        }

        multiLanguageSets.forEach(function (sampleCollection) {
            // Create selector element if not existing
            if (sampleCollection.length > 1) {

                if (sampleCollection.every(function(element) {
                    return element.classList.contains("hidden");
                })) {
                    sampleCollection[0].classList.remove("hidden");
                }

                // Add the multi-lang selector
                if (sampleCollection[0].previousElementSibling == null ||
                    !sampleCollection[0].previousElementSibling.classList.contains("multi-language-selector")) {

                    var languageSelectorFragment = document.createDocumentFragment();
                    var multiLanguageSelectorElement = document.createElement("div");
                    multiLanguageSelectorElement.classList.add("multi-language-selector");
                    languageSelectorFragment.appendChild(multiLanguageSelectorElement);

                    sampleCollection.forEach(function (sampleEl) {
                        var optionEl = document.createElement("code");
                        var sampleLanguage = sampleEl.getAttribute("data-lang");
                        optionEl.setAttribute("data-lang", sampleLanguage);
                        optionEl.setAttribute("role", "button");
                        optionEl.classList.add("language-option");

                        optionEl.innerText = makeTitleForSnippetSelector(sampleLanguage);

                        optionEl.addEventListener("click", function updatePreferredLanguage(evt) {
                            var optionId = optionEl.getAttribute("data-lang");
                            var isOptionBuild = isBuild(optionId);
                            var isOptionLang = isLang(optionId);
                            var isOptionConfig = isConfig(optionId);
                            if (isOptionBuild) {
                                window.localStorage.setItem(LOCALSTORAGE_KEY_BUILD, optionId);
                                // keep the language and the build in sync
                                window.localStorage.setItem(LOCALSTORAGE_KEY_LANG, languageOfBuild(optionId, initPreferredLanguage()));
                            }
                            if (isOptionLang) {
                                window.localStorage.setItem(LOCALSTORAGE_KEY_LANG, optionId);
                                window.localStorage.setItem(LOCALSTORAGE_KEY_BUILD, buildOfLanguage(optionId, initPreferredBuild()));
                            }
                            if (isOptionConfig) {
                                window.localStorage.setItem(LOCALSTORAGE_KEY_CONFIG, optionId);
                            }

                            switchSampleLanguage(initPreferredLanguage(), initPreferredBuild(), isOptionConfig ? optionId : initPreferredConfig());

                            // scroll to multi-lange selector. Offset the scroll a little bit to focus.
                            optionEl.scrollIntoView();
                            var offset = 150;
                            window.scrollBy(0, -offset);
                        });
                        multiLanguageSelectorElement.appendChild(optionEl);
                    });
                    sampleCollection[0].parentNode.insertBefore(languageSelectorFragment, sampleCollection[0]);
                    // Insert title node prior to selector if title is present in sample collections, and remove duplicate title nodes
                    if (sampleCollection[0].getElementsByClassName("title").length > 0) {
                        var titleFragment =  document.createDocumentFragment();
                        var titleContainerFragment = document.createElement("div");
                        titleContainerFragment.classList.add("paragraph");
                        titleFragment.appendChild(titleContainerFragment);
                        var titleEl = sampleCollection[0].getElementsByClassName("title")[0].cloneNode(true);
                        titleContainerFragment.appendChild(titleEl);
                        sampleCollection.forEach(function(element) {
                            var titleElementsToRemove = element.getElementsByClassName("title");
                            if(titleElementsToRemove.length > 0) {
                                for (var i = 0; i < titleElementsToRemove.length; i++) {
                                    titleElementsToRemove[i].parentNode.removeChild(titleElementsToRemove[i]);
                                }
                            }
                        });
                        sampleCollection[0].parentNode.insertBefore(titleFragment, multiLanguageSelectorElement);
                    }
                }
            }
        });
    }

    switchSampleLanguage(preferredLanguage, preferredBuild, preferredConfig);
}

function createCopyToClipboardElement() {
    var copyToClipboardDiv = document.createElement("div");
    var copyToClipboardSpan = document.createElement("span");
    copyToClipboardSpan.setAttribute("class", "copytoclipboard");
    copyToClipboardSpan.setAttribute("onclick", "copyToClipboard(this);");
    copyToClipboardSpan.innerText = "Copy to Clipboard";
    copyToClipboardDiv.appendChild(copyToClipboardSpan);
    return copyToClipboardDiv;
}

function postProcessCodeCallouts() {
    var calloutClass = "conum";
    var matches = document.querySelectorAll("b."+calloutClass);
    if (matches != null) {
        matches.forEach(function(item) {
            var number = item.textContent.replace("(", "").replace(")", "");
            var i = document.createElement('i');
            i.setAttribute("class","conum");
            i.setAttribute("data-value", number);
            item.parentNode.insertBefore(i, item);
            item.removeAttribute("class");
        });
    }
}

document.addEventListener("DOMContentLoaded", function(event) {
    addCopyToClipboardButtons();
    postProcessCodeBlocks();
    postProcessCodeCallouts();
});
