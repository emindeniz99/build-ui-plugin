# Changelog

## 0.1.0 (2026-12-18)


### Features

* **checker:** check a uiPanel's html with the single-file rules ([e3e7246](https://github.com/emindeniz99/build-ui-plugin/commit/e3e7246c9032141aa5496252f34542dfd69611dd))
* **checker:** say what to do about a conditional schema keyword ([b17ebef](https://github.com/emindeniz99/build-ui-plugin/commit/b17ebefe0dbf70fed2ba3b1b43c4e015ca42afc3))
* **checker:** type the dataSources answer and let it go without arguments ([064c3fa](https://github.com/emindeniz99/build-ui-plugin/commit/064c3fa5937d1f38c8f2df714bf1287a92f39ce5))
* **checker:** type ui.watch and catch a misread answer field ([50f0bf2](https://github.com/emindeniz99/build-ui-plugin/commit/50f0bf22afe1ecbeac483b5c76eb6e275e428555))
* **checker:** warn when a form's module never mentions setValue ([334b041](https://github.com/emindeniz99/build-ui-plugin/commit/334b0418258ed545179ebdd173f6c9ae517655d1))
* **checker:** warn when a parameter's default fails its schema ([450078e](https://github.com/emindeniz99/build-ui-plugin/commit/450078eac838bc13d7b1998f3772d8bfc229ee2b))
* **docs:** say in the release example when a ref is not in the list ([a24c5ef](https://github.com/emindeniz99/build-ui-plugin/commit/a24c5efa544a0932370acb6caff78628081a0da5))
* **js:** pack the author tools into a release archive ([2904858](https://github.com/emindeniz99/build-ui-plugin/commit/290485827d94716d7b2aa721865c3ce0323b235b))
* **plugin:** add help for every field of uiParameter and uiPanel ([f503970](https://github.com/emindeniz99/build-ui-plugin/commit/f5039703b2551c1664967010f9f18fae61a1f902))
* **plugin:** add readUiParameter to read a value as Map and List ([dbc42e7](https://github.com/emindeniz99/build-ui-plugin/commit/dbc42e7f141c44ccc4cbf755862b03a1e8623af4))
* **plugin:** add ui.watch for live data in the page and the sandbox ([8080b95](https://github.com/emindeniz99/build-ui-plugin/commit/8080b95406827d72b18b54bbf2a1cb9932e42871))
* **plugin:** answer a browser's refused value with a Jenkins page ([e76aac7](https://github.com/emindeniz99/build-ui-plugin/commit/e76aac7796103cd5ab3a13e7071e9d1dafb22830))
* **plugin:** answer a refused query with the reason as JSON ([ef15ae2](https://github.com/emindeniz99/build-ui-plugin/commit/ef15ae2713e8e42a99064e42b64e082487752ca2))
* **plugin:** bring back what the user entered after a refused submit ([76f9d6d](https://github.com/emindeniz99/build-ui-plugin/commit/76f9d6d6dea962d86fdb6275684a102499f9e67d))
* **plugin:** draw a form from its schema while its code waits ([de065b6](https://github.com/emindeniz99/build-ui-plugin/commit/de065b69811badb57702f6f566c3f2e7f2b1cc55))
* **plugin:** fail a build that reads a default failing its schema ([ef4fc40](https://github.com/emindeniz99/build-ui-plugin/commit/ef4fc402ebd8ac3098209649ffc1a7d78e15f382))
* **plugin:** fail another plugin's build when it uses an internal class ([722f283](https://github.com/emindeniz99/build-ui-plugin/commit/722f283cc08337a8e35559b2ae634ed765dfb403))
* **plugin:** give forms and panels Jenkins's look by default ([c7bb210](https://github.com/emindeniz99/build-ui-plugin/commit/c7bb210e8a0cbfeef5700fdc9bcbbd65cb5e8102))
* **plugin:** let a schema alone draw a form with schema-form ([f960929](https://github.com/emindeniz99/build-ui-plugin/commit/f960929a52741c479347528c58b49b754b26f29a))
* **plugin:** let admins connect HTTP JSON data sources from the settings ([4dd2364](https://github.com/emindeniz99/build-ui-plugin/commit/4dd23641a25b9fa0fed07f95f5cc3a2d19a66255))
* **plugin:** let an admin limit a source to one folder's readers ([d5ef262](https://github.com/emindeniz99/build-ui-plugin/commit/d5ef2623c0b9aa7d9431b4fa86bd8a4bf91439e9))
* **plugin:** let data sources POST JSON and use Basic auth or mTLS ([7a1d5e6](https://github.com/emindeniz99/build-ui-plugin/commit/7a1d5e679fa641ff1889cf484be0cfc97e4bb0c9))
* **plugin:** list a job's refused builds on its page ([d0e6a05](https://github.com/emindeniz99/build-ui-plugin/commit/d0e6a058e311c17f8be484a733e013b62f362a09))
* **plugin:** log when a source starts to fail and when it works again ([2c8b0e6](https://github.com/emindeniz99/build-ui-plugin/commit/2c8b0e6baf6e6cb11da6ba54e479e05e3ee068e7))
* **plugin:** mark the extension API beta and two features experimental ([b4dcbba](https://github.com/emindeniz99/build-ui-plugin/commit/b4dcbbad8a67321e007a44b84f706f774ae8010a))
* **plugin:** say "Loading the form…" while a form loads ([184cd4a](https://github.com/emindeniz99/build-ui-plugin/commit/184cd4a52977e85e9cb7bbf86231d29cecaca068))
* **plugin:** say on the refusal page that Back keeps the input ([d8337b6](https://github.com/emindeniz99/build-ui-plugin/commit/d8337b65ea8f2e1d74d8b61a4dacb96a03d706fa))
* **plugin:** show a build's value as indented JSON on its Parameters page ([6676536](https://github.com/emindeniz99/build-ui-plugin/commit/6676536fa30d6d7ac5ef4e9bfcbc030ffde8886c))
* **plugin:** show why a submit was refused above the restored form ([19f0662](https://github.com/emindeniz99/build-ui-plugin/commit/19f0662b3a4e0db2d5857b84522e54dbf60af997))
* **plugin:** split a uiPanel's single-file html like a form's ([cbfb95c](https://github.com/emindeniz99/build-ui-plugin/commit/cbfb95ce6b3bfd8236d9baed17167a8d18ccbdc1))
* **plugin:** warn at start about a source or server that cannot work ([dbabfb6](https://github.com/emindeniz99/build-ui-plugin/commit/dbabfb65ce7ff1b0dc4c728b4f1298a456104a4b))
* **preview:** let a fixture answer late or fail with $delay and $error ([3e5d4c1](https://github.com/emindeniz99/build-ui-plugin/commit/3e5d4c1ba95bb2ee626dc94488abab881a759148))
* **preview:** name the Jenkinsfile line of an error thrown in mount ([e55969b](https://github.com/emindeniz99/build-ui-plugin/commit/e55969b324e02515e5c15224bcc4cd72c4b7d173))
* **preview:** say what JSON dropped from a value passed to setValue ([d95e055](https://github.com/emindeniz99/build-ui-plugin/commit/d95e055e260bfe26a8535d022d61f2b99ee9279c))
* **preview:** warn when a fixture lacks a field Jenkins always sends ([496e37e](https://github.com/emindeniz99/build-ui-plugin/commit/496e37e3ed14d2253bb35d0c8694fa156d4524a4))
* **runtimes:** mark required properties in schema-form ([701afb1](https://github.com/emindeniz99/build-ui-plugin/commit/701afb1c31a3698f33a18d7e3a66f306bbc0ea37))
* **runtimes:** offer the JSON field when a form loads for over 5 s ([b0eb1a4](https://github.com/emindeniz99/build-ui-plugin/commit/b0eb1a4e948b4188d489e2f2860ab07419c4de59))


### Bug Fixes

* **checker:** answer --help, a folder and a Jenkinsfile with what to do ([0024f3d](https://github.com/emindeniz99/build-ui-plugin/commit/0024f3dbf053b3f1fbb582e3d9f8a6d162c7dff1))
* **checker:** count the warnings in the summary line ([d1370fb](https://github.com/emindeniz99/build-ui-plugin/commit/d1370fb9783e1ec90366aaafc249dae373ec1828))
* **checker:** fail a Jenkinsfile that Jenkins cannot compile ([f43cc2f](https://github.com/emindeniz99/build-ui-plugin/commit/f43cc2f8a75804f91fd27bcb32ba9644591e5b7e))
* **checker:** locate schema errors and explain a lost backslash ([533091f](https://github.com/emindeniz99/build-ui-plugin/commit/533091fc626e6ed26d3fe20c988a3c11d327e3ff))
* **checker:** name title and description in the list of keywords ([9e27072](https://github.com/emindeniz99/build-ui-plugin/commit/9e2707247a04cb6c6b123f535b89c9ab5352716c))
* **checker:** refuse a CDATA section in single-file html ([e9fd24d](https://github.com/emindeniz99/build-ui-plugin/commit/e9fd24df9fd276fc6d2ec67c073c16c59afba644))
* **checker:** say that a Pipeline build reading a bad default fails ([45152ac](https://github.com/emindeniz99/build-ui-plugin/commit/45152ac299147ea97f891a0cd3c4a3813a14fe16))
* **checker:** skip did-you-mean candidates too far off in length ([885df4e](https://github.com/emindeniz99/build-ui-plugin/commit/885df4e586062b0bb3ab246536332869633e32de))
* **checker:** suggest the keyword a schema typo was meant to be ([c53e0c1](https://github.com/emindeniz99/build-ui-plugin/commit/c53e0c153d29c799bf13aa55934d75bcd883dd3a))
* **checker:** type gitRefs paging, search and repository arguments ([0595013](https://github.com/emindeniz99/build-ui-plugin/commit/0595013b9b91c5b041c2dde1865d9bd6c6ae922f))
* **docs:** call a release ref missing only when the repository lacks it ([d4628f9](https://github.com/emindeniz99/build-ui-plugin/commit/d4628f9dcc9aa6fddad7c883adad9c4774e17e19))
* **docs:** count the deploy console's time units in a way TypeScript types ([b78b2dd](https://github.com/emindeniz99/build-ui-plugin/commit/b78b2ddcb293fc29a5d3095bfde33785f344f28d))
* **docs:** keep "unknown" apart from "none" in the example forms ([08806f1](https://github.com/emindeniz99/build-ui-plugin/commit/08806f195b9162a5681f332d056b4c2f11de2606))
* **docs:** let the example forms shrink to a phone's width ([72958f0](https://github.com/emindeniz99/build-ui-plugin/commit/72958f08e5fcd033ae456d53f800dcb79505f50c))
* **docs:** show selection and focus in the examples without colour ([03404e8](https://github.com/emindeniz99/build-ui-plugin/commit/03404e881bbf64ba15448bde2f89f4d9610827e9))
* **docs:** show the tag the release example submits ([4aed81e](https://github.com/emindeniz99/build-ui-plugin/commit/4aed81e181ce862cbfe06404e90a44cb221a3450))
* **js:** accept Firefox's log for a missing plugin's module ([03f270d](https://github.com/emindeniz99/build-ui-plugin/commit/03f270d80a26cedb7543b29ad1ad14240cf91797))
* **js:** drop Firefox's error for a fetch that navigation cancels ([cfb385a](https://github.com/emindeniz99/build-ui-plugin/commit/cfb385ad59fd21a226b94994a4a6afe3a50f74ac))
* **plugin:** answer "gitRefs needs the Git plugin" without Git ([47debb7](https://github.com/emindeniz99/build-ui-plugin/commit/47debb7a92bfd946b6eee2833cd758963adb3aba))
* **plugin:** bound the answer cache by size as well as count ([7db1b6b](https://github.com/emindeniz99/build-ui-plugin/commit/7db1b6baa256f9ec8c8b4fb4b4a0d4593938599c))
* **plugin:** bound the memory gitRefs holds for large repositories ([47b981b](https://github.com/emindeniz99/build-ui-plugin/commit/47b981b6b97e56f9afd1831b207acc0477004417))
* **plugin:** bound what a regular expression can cost the controller ([7f3b592](https://github.com/emindeniz99/build-ui-plugin/commit/7f3b592fae2107c7770d03d2b90df996a0d91e1e))
* **plugin:** call the map's own size in AnswerCache so SpotBugs passes ([2ee7882](https://github.com/emindeniz99/build-ui-plugin/commit/2ee7882e5d1dba29e4626d18f14bdb8bd80c218b))
* **plugin:** cap the Git listings that queue checks start ([a617ffa](https://github.com/emindeniz99/build-ui-plugin/commit/a617ffab50724c3e042a9df79745e135f18ff742))
* **plugin:** fetch a form's module before importing it ([8eea985](https://github.com/emindeniz99/build-ui-plugin/commit/8eea9857946a76e90d2fa7bfd21721781d159d92))
* **plugin:** flag an ArgoCD server that has no name ([142e138](https://github.com/emindeniz99/build-ui-plugin/commit/142e138fd7eb1ccacb5d88aada94f87606d14536))
* **plugin:** give each part of the approved text its length ([361ca9b](https://github.com/emindeniz99/build-ui-plugin/commit/361ca9bfc13b69861a219b6f46ad7cb8eb24782e))
* **plugin:** hold gitRefs to the limits a checkout of the job has ([0100127](https://github.com/emindeniz99/build-ui-plugin/commit/0100127fa213e82b63c0680015889c1d37aac1de))
* **plugin:** ignore a form's ui calls once its signal has fired ([c6f7004](https://github.com/emindeniz99/build-ui-plugin/commit/c6f700408921e69402a413c5733025a043347a09))
* **plugin:** keep a focused field out from under the sticky Build bar ([cd0e964](https://github.com/emindeniz99/build-ui-plugin/commit/cd0e9649f8d678c1dbf684911eed2f38fc5343a3))
* **plugin:** keep a JSON-field value for a refused submit ([759f954](https://github.com/emindeniz99/build-ui-plugin/commit/759f95464802323a5ec4746c6796ea3d17918b9a))
* **plugin:** keep a refused value per form, not per job and parameter ([53ba94b](https://github.com/emindeniz99/build-ui-plugin/commit/53ba94b67ef026e3262232e4765aa29de9904e34))
* **plugin:** keep a slow Git server or API from taking request threads ([15df7b3](https://github.com/emindeniz99/build-ui-plugin/commit/15df7b31c39047e9773e2223c56f0ff0410ec00d))
* **plugin:** keep rem at the page's size in the sandbox frame ([608cc39](https://github.com/emindeniz99/build-ui-plugin/commit/608cc395cdf4d4efddf560eaaa169e9a50b108d2))
* **plugin:** keep the value's box clear of its frame on Parameters ([6150fd4](https://github.com/emindeniz99/build-ui-plugin/commit/6150fd4b5845227a12fab6b88ca9fa8d7309d40e))
* **plugin:** keep URLs and credentials out of data-source errors ([a4e16b2](https://github.com/emindeniz99/build-ui-plugin/commit/a4e16b24db656b6f0bb1493256c8b982fc9a0be6))
* **plugin:** leave the credential ID out of a failed Git listing ([aeb7690](https://github.com/emindeniz99/build-ui-plugin/commit/aeb769066c74521763c4694501b9c1865c42ff45))
* **plugin:** let an input step's Abort through while its form loads ([51f01a9](https://github.com/emindeniz99/build-ui-plugin/commit/51f01a9edfffec383ab7f70585e41d73b4069f59))
* **plugin:** let Jenkins core load host.js as a classic script ([c9ac668](https://github.com/emindeniz99/build-ui-plugin/commit/c9ac66893648dcb20956ca5d88f066ce5b206bf2))
* **plugin:** let Rebuild's form read a formFrom folder ([e521a2c](https://github.com/emindeniz99/build-ui-plugin/commit/e521a2ce099949db90f9f17579b50a5fed3f126e))
* **plugin:** limit the size of form code and of a build's panels ([c09e664](https://github.com/emindeniz99/build-ui-plugin/commit/c09e664df8f35c2edfd88089529ac87297f65e92))
* **plugin:** limit waiting requests per server and user, not per query ([e381b57](https://github.com/emindeniz99/build-ui-plugin/commit/e381b571b5920eb833c0e9ae27bfaa5c82b6205f))
* **plugin:** log a refused queued build on one line ([6230633](https://github.com/emindeniz99/build-ui-plugin/commit/6230633f3e535ce380885cdc06d48045ff4ce72a))
* **plugin:** log the causes with the WARNING that a server failed ([c2b8024](https://github.com/emindeniz99/build-ui-plugin/commit/c2b80243e6a5e21ac18c846c833ebe0772db8b43))
* **plugin:** make ui.setValue(undefined) throw ([294a689](https://github.com/emindeniz99/build-ui-plugin/commit/294a689aaff1ebcca81447b04d3b48624aa8659b))
* **plugin:** name a remote's missing credential when its listing fails ([d4b716f](https://github.com/emindeniz99/build-ui-plugin/commit/d4b716f3aed325b60a181a66beaeb94264ada45e))
* **plugin:** name the annotations when refusing a schema keyword ([1575bc2](https://github.com/emindeniz99/build-ui-plugin/commit/1575bc2d0276a3d4e90554681e997538e21e20f1))
* **plugin:** name the fallback JSON field for screen readers ([23b8a18](https://github.com/emindeniz99/build-ui-plugin/commit/23b8a18998a7ec81672a00eb9d192f999cf5df32))
* **plugin:** name the missing field in the "required" message ([1d21dff](https://github.com/emindeniz99/build-ui-plugin/commit/1d21dff94af4a1f1dc35a06744afd8e2a2eb7338))
* **plugin:** offer a value only to later builds in the bad-default error ([03d1dcf](https://github.com/emindeniz99/build-ui-plugin/commit/03d1dcf82512c33fadaae63b159ff979f7650d3f))
* **plugin:** put space below each panel on a build page ([46728e4](https://github.com/emindeniz99/build-ui-plugin/commit/46728e41dc6a25d8463886ca3efd122aa39dff3c))
* **plugin:** queue a build started while calls to other servers pause ([9d48b26](https://github.com/emindeniz99/build-ui-plugin/commit/9d48b263bfe6798a1a9829c42bae064089967908))
* **plugin:** read a config.xml without a runtime as the default quietly ([271acca](https://github.com/emindeniz99/build-ui-plugin/commit/271acca345ccc5d64c59e8ee0a07250961b0d13a))
* **plugin:** read a waiting form's schema once ([83f2996](https://github.com/emindeniz99/build-ui-plugin/commit/83f2996cdae1a1010cde29517e36335603fea5d9))
* **plugin:** read fields from each element of an answer that is a list ([f34a438](https://github.com/emindeniz99/build-ui-plugin/commit/f34a4385dc5641fdc8de9b7f46d1c3e2eeb33d59))
* **plugin:** read the cached default through one null check ([3480547](https://github.com/emindeniz99/build-ui-plugin/commit/3480547c673406110476450316394b15148a2092))
* **plugin:** refuse a CDATA section in single-file form HTML ([5def029](https://github.com/emindeniz99/build-ui-plugin/commit/5def0298ab66ac79a8b50f0cdba693362b030d99))
* **plugin:** refuse a count keyword that is not a Java int ([1c11955](https://github.com/emindeniz99/build-ui-plugin/commit/1c11955cf941acf671d08bc6d82ef918341a8a37))
* **plugin:** refuse a value with text after its JSON document ([ae4899d](https://github.com/emindeniz99/build-ui-plugin/commit/ae4899dc913db53ddd37d29a49b9cfc7e0e9ce87))
* **plugin:** refuse an input step's Git ref no page could check ([6c04ddf](https://github.com/emindeniz99/build-ui-plugin/commit/6c04ddf05a7af103a98b30f6159b13ba5a79d116))
* **plugin:** refuse the data provider ids "." and ".." in host.js ([aa945f5](https://github.com/emindeniz99/build-ui-plugin/commit/aa945f526814218cc3c482b88dcaa41e07d822e7))
* **plugin:** refuse two sources with one ID or two servers with one name ([7af23f5](https://github.com/emindeniz99/build-ui-plugin/commit/7af23f5d0f2d7cce35d7a0bb86b0a5bf94d5c395))
* **plugin:** remove the 5 s JSON button once a slow form has mounted ([3b9a4b4](https://github.com/emindeniz99/build-ui-plugin/commit/3b9a4b4e130722d9536988ad2f95e36f172c6f74))
* **plugin:** run the sandbox frame document only in host.js's frame ([e89d8da](https://github.com/emindeniz99/build-ui-plugin/commit/e89d8daa2dd2ce7bd29c693aacb061a0a5e3f2d3))
* **plugin:** say Back keeps the value only where the page keeps it ([1ebda1f](https://github.com/emindeniz99/build-ui-plugin/commit/1ebda1fcaa94600a2ced0fab76865b0f631d7eb5))
* **plugin:** say in plain words why a Git listing failed ([4d73201](https://github.com/emindeniz99/build-ui-plugin/commit/4d73201d8c9ad70a0f4d16b87de015fb74342898))
* **plugin:** say what a fields or patterns line must look like ([204856d](https://github.com/emindeniz99/build-ui-plugin/commit/204856d64b38bedd276d024f67e60478c85c4746))
* **plugin:** say why a data source's pattern does not compile ([0362779](https://github.com/emindeniz99/build-ui-plugin/commit/0362779b296ba41c64d688bfbf9a228a77e044ff))
* **plugin:** share one HTTP client for data sources without a certificate ([5d96a9e](https://github.com/emindeniz99/build-ui-plugin/commit/5d96a9e9d283c74efa5e705cb3838430aa709542))
* **plugin:** show a failed panel's data as text, not in a field ([5c587bc](https://github.com/emindeniz99/build-ui-plugin/commit/5c587bc702f9a93a3ab9e13bfe4ac923d4452f4c))
* **plugin:** show a parameter description escaped once, not twice ([2c7f0d8](https://github.com/emindeniz99/build-ui-plugin/commit/2c7f0d807652e87c53b0f75a671276918b0d730e))
* **plugin:** show a refusal only above the input it came from ([cc3d4da](https://github.com/emindeniz99/build-ui-plugin/commit/cc3d4da1f7ac6ce56f454b3fb061f8e40eb35c01))
* **plugin:** show a refusal only on its form, above its parameter ([6dd9e78](https://github.com/emindeniz99/build-ui-plugin/commit/6dd9e7819ada955d979c6ff9e634ca17df6f696a))
* **plugin:** show keyboard focus in forced-colours mode ([3a4503a](https://github.com/emindeniz99/build-ui-plugin/commit/3a4503a6b897035c34dd954b583a828c062fa73c))
* **plugin:** show the escape for a literal brace in the body help ([b5bdcc5](https://github.com/emindeniz99/build-ui-plugin/commit/b5bdcc53f4920e30c23a6833265e6ce3fe8b8cb1))
* **plugin:** show the form of a URL when an ArgoCD URL is not one ([c01ebfa](https://github.com/emindeniz99/build-ui-plugin/commit/c01ebfa5ac63be597c19eb1619b383236ec3ccc0))
* **plugin:** skip a paused ref check only on build and buildWithParameters ([b2ca4bc](https://github.com/emindeniz99/build-ui-plugin/commit/b2ca4bc6253c0a485c7003a30b73af4791f29e13))
* **plugin:** skip did-you-mean candidates too far off in length ([cb4d64c](https://github.com/emindeniz99/build-ui-plugin/commit/cb4d64c439e56a0522c32c4add9a4b528db49c35))
* **plugin:** stop an admin's page view from approving form code ([b2cf1b2](https://github.com/emindeniz99/build-ui-plugin/commit/b2cf1b2bfa19fe98b0ef111b17cd749ea2c4e3da))
* **plugin:** stop core's dialog posting Build while a form loads ([ba62769](https://github.com/emindeniz99/build-ui-plugin/commit/ba62769d92561903128ab39808468a5d6b867c60))
* **plugin:** stop the REST API from reading a formFrom default ([6dcd15e](https://github.com/emindeniz99/build-ui-plugin/commit/6dcd15eade301a9d50ce17996b813f1daadbf1ec))
* **plugin:** suggest the keyword a schema typo was meant to be ([4fba253](https://github.com/emindeniz99/build-ui-plugin/commit/4fba253876fec0384bd65179dbe403565597a671))
* **plugin:** warn about clear text only when a source has a credential ([ea71303](https://github.com/emindeniz99/build-ui-plugin/commit/ea71303d9fecfabe0fe498c542c2e94849a74997))
* **plugin:** write "1 character", "1 item" and "1 property" ([5ac8ed9](https://github.com/emindeniz99/build-ui-plugin/commit/5ac8ed9d8616e177a3d1ed7e7c5e09bbac96d8b6))
* **plugin:** write the settings file once per save of the page ([a60002d](https://github.com/emindeniz99/build-ui-plugin/commit/a60002d4032f36bf441077353b84cdf27b5c8791))
* **preview:** answer --help with the usage and the options ([5bd76b4](https://github.com/emindeniz99/build-ui-plugin/commit/5bd76b41c7bfaf73821b8e98ff497b83f42fbba0))
* **preview:** answer the browser's favicon request with 204 ([5664b52](https://github.com/emindeniz99/build-ui-plugin/commit/5664b52415953086db2eb8ef5aa63814afd16608))
* **preview:** ask "did you mean" before hinting to add a provider id ([33c4698](https://github.com/emindeniz99/build-ui-plugin/commit/33c469811c25125e1d7408776bc25111a99e454c))
* **preview:** check x-git-ref in the verdict against the data file ([9f44d45](https://github.com/emindeniz99/build-ui-plugin/commit/9f44d45e06dba1470039300823e5396c07ee0c29))
* **preview:** let the page heading wrap on a narrow screen ([1e08f32](https://github.com/emindeniz99/build-ui-plugin/commit/1e08f32b2ef89d5187dd75055e1ae6c49faec5c9))
* **preview:** name a target outside the working directory in full ([f9b2a73](https://github.com/emindeniz99/build-ui-plugin/commit/f9b2a73fe8045e02080fba7914186ea7a3820bff))
* **preview:** name the JSON field as the Jenkins page does ([8bca2d1](https://github.com/emindeniz99/build-ui-plugin/commit/8bca2d1ccc7661cb8a409891be15de79bde81753))
* **preview:** refuse POSTs from other sites and strip control bytes ([b15db18](https://github.com/emindeniz99/build-ui-plugin/commit/b15db18112aa8c9d8e65ec86a824d893060c649b))
* **preview:** show a parameter's description above the form ([15a6429](https://github.com/emindeniz99/build-ui-plugin/commit/15a6429ae1a9a03f4cca11462a7ebeb97ed5ebd4))
* **runtimes:** drop an optional object a cleared field leaves empty ([40a7c46](https://github.com/emindeniz99/build-ui-plugin/commit/40a7c46e5c1dd0993771be25f3ddcd7ece8dac4a))
* **runtimes:** hold Build while a form is still loading ([aa6ebe3](https://github.com/emindeniz99/build-ui-plugin/commit/aa6ebe32aa60a1b559630407dda9ac7d3bc43be2))
* **runtimes:** keep a refused value on reload, drop other jobs' values ([6979e0c](https://github.com/emindeniz99/build-ui-plugin/commit/6979e0c74c63491463420788dcd1fbb07eb248ec))
* **runtimes:** let the Jenkins look style schema-form's fields ([ae531a2](https://github.com/emindeniz99/build-ui-plugin/commit/ae531a264d696811afc56d0d0ba83fb34e46f4a0))
* **runtimes:** listen for focus on the shadow root, not the host ([62e4821](https://github.com/emindeniz99/build-ui-plugin/commit/62e4821d7718dadfafb09c839943beabdcc72cb7))
* **runtimes:** offer the JSON field while a form's mount has not returned ([057c86b](https://github.com/emindeniz99/build-ui-plugin/commit/057c86ba913c26675bf307e42b66d3b69377a182))
* **runtimes:** refuse a cleared required text field in schema-form ([a71d2f1](https://github.com/emindeniz99/build-ui-plugin/commit/a71d2f136d7695a1b0316cccb7ada7a65c4c29da))
* **runtimes:** scroll a focused field clear of the sticky Build bar ([c835b11](https://github.com/emindeniz99/build-ui-plugin/commit/c835b110fd66ad94652b81b17c85f587a2c73ff2))


### Performance

* **plugin:** answer 304 for sandbox scripts a browser already has ([937cc37](https://github.com/emindeniz99/build-ui-plugin/commit/937cc377d01723c111890dfef84e200faab6b5a5))
* **plugin:** ask for refused builds only when a job's page lists them ([729df80](https://github.com/emindeniz99/build-ui-plugin/commit/729df80afb02a1474f621c165e1c69ca53ae2abb))
* **plugin:** read formFrom files again only when the head moved ([255fe78](https://github.com/emindeniz99/build-ui-plugin/commit/255fe7895d488ede3057fa91f86c9da324eb3688))


### Build

* **ci:** cut releases from a release-please pull request ([89a6653](https://github.com/emindeniz99/build-ui-plugin/commit/89a6653424ecc1f87541c6cebc00592b3e3e4fe1))
* **runtimes:** rebuild schema-form for the optional-object fix ([3c67afd](https://github.com/emindeniz99/build-ui-plugin/commit/3c67afd7ecbf269ac32de2fb3c4b0757c8af4f91))
* **runtimes:** rebuild the bundles for the minor and patch updates ([1ddbeab](https://github.com/emindeniz99/build-ui-plugin/commit/1ddbeabd0064289e3c9023bd01b3371880fbdbc0))
* **runtimes:** rebuild the schema-form bundle for the cleared-field fix ([0014f6b](https://github.com/emindeniz99/build-ui-plugin/commit/0014f6b3de14c7058c3afd5fff4014f0103873d7))

### 0.1.0 highlights

The first release. It needs Jenkins 2.541.1 or newer and Java 17. The
project grew in a monorepo before this release; this repository keeps that
history.

#### Forms

- `uiParameter`: a build parameter whose form the Jenkinsfile writes as an ES
  module with HTML and CSS. The value is one JSON string in `params.NAME`,
  validated on the controller against a JSON Schema subset on every path: the
  form, `buildWithParameters`, the Pipeline `build` step and the build queue.
- A schema keyword outside the subset fails when the job is configured,
  with the checker's message: the supported keywords, then the annotations
  with `title` and `description` first, and for a conditional keyword such
  as `if` what to do instead. A likely typo gets "did you mean" instead
  (`requried`, `minlength`), and one save names every unknown keyword. A
  count keyword such as `maxLength` must be an integer from 0 to 2147483647,
  in the controller and in the checker alike.
- A Pipeline build that reads `params` while one of its uiParameters has no
  value and a default that fails the schema fails, with a message that names
  the parameter, the errors and where to fix the default. This covers the
  first build of a Pipeline job, which runs before the job has the parameter
  and so before the queue can check it. That build cannot be given a value,
  so the message offers a value only for later builds, and only when the
  job defines the parameter. The REST API still lists such a default.
- `readUiParameter('NAME')`, a Pipeline step, returns the value as plain
  maps, lists, strings, numbers, booleans and null, which the Pipeline
  sandbox allows with no script approval and no Pipeline Utility Steps. A
  default it reads must pass the schema, or the step fails with the reason.
- Runtimes: `preact11-htm3` (Preact 11.3.0, htm 3.1.1), `none` (plain DOM),
  `schema-form` (a form drawn from the schema alone, with `x-show-if`) and
  `alpine3-csp` (Alpine 3.17.6, CSP build). Alpine starts only inside the
  form; `Alpine.start()` throws.
- A parameter with a `schema` and no `module` and no `html` needs no
  `runtime` line: `schema-form` draws it. The checker and the preview follow
  the same rule; the checker warns when a `runtime` line has no effect.
- `schema-form` marks each property in its object's `required` list:
  "(required)" after the label, and `required` and `aria-required` on the
  input; a checkbox group or a nested object says it in its legend. A
  boolean is not marked, because its box always sends `true` or `false`.
  The marks do not stop a submit; the controller still checks the value.
- An empty required text field in `schema-form` sends no key, so the
  controller refuses it as missing, whether the person cleared it or never
  typed in it. Before, a cleared field sent `""`, which `required` accepts.
  An optional nested object left empty that way sends no key either.
- Works in Pipeline and freestyle jobs, in `input` steps
  (`input parameters: [uiParameter(...)]`), and as panels on the build page
  (`uiPanel` step).
- A build's Parameters page shows the value as indented JSON, with a button
  that copies the stored value. The queue shows the first 200 characters of
  a value.
- A job's page lists the last five builds that a value check refused or
  cancelled in the queue, with the time, the reason and what started them,
  for everyone who may read the job. The list is kept in memory until
  Jenkins restarts.
- Each field of `uiParameter` on the job configuration page, and each
  argument of `uiPanel` in Pipeline Syntax, has a help text that ends with
  a link to its section of the form reference.
- Job DSL and Configuration as Code: a seed script or JCasC's `jobs:`
  section defines a `uiParameter` with the same fields
  (`parameters { uiParameter { name('X'); ... } }`), and the job has its form
  before its first build. `examples/jenkins-as-code/` holds a seed script and
  one `jenkins.yaml` with credentials, build-ui's settings and a job (tested).
- Two forms on one page share one download of their runtime.
- While a form loads, the page says "Loading the form…" where the form
  will be, in a sandboxed frame too. Before, it showed the raw JSON field,
  or nothing for a sandboxed form. The JSON field comes back when a form
  cannot load. Build does nothing until the form has loaded, so it cannot
  start a build with a default nobody has seen; an input step's Abort still
  works meanwhile. This also holds in the in-page Build dialog of Jenkins
  2.580, which posts the form itself. A form still loading after
  5 s gets a button that gives up the form for the JSON field, which Build
  then sends, also in Firefox and Safari while the form's code has not
  arrived. When the form loads after that, the button goes, so it cannot
  throw a working form away. A form whose `mount` returns after the button
  was pressed can no longer
  write over the JSON field or start queries: `ui.setValue` does nothing
  and `ui.query` and `ui.watch` ask nothing once the form's `signal` has
  fired.
- A panel that cannot load shows its data as indented JSON text under the
  error. Before, the data sat on one line in a small read-only field.
- `ui.setValue(undefined)` throws a `TypeError`, and the form shows the
  message. Before, the form submitted the text `undefined`, which the
  controller refuses, or kept its old value in a sandboxed frame, both
  without a word to the author.
- A browser whose value the controller refuses gets the reason as a page in
  Jenkins's layout, under the job or the paused build, still with HTTP 400.
  Before, it got one line of plain text on an empty page. Scripts and
  other clients that do not ask for `text/html` keep the plain text. After
  a refused form whose page keeps the value, the page says "Go back to the
  form: it keeps what you entered."; it does not say so for a parameter
  shown only as the JSON field, or for a form drawn without a job.
- A missing required property is named at its own place in the value, by
  the title its field is labelled with where the schema gives one:
  `/reason: Reason for the deploy is required`, or `/env: is required`.
  Before, it read `/: is missing required property 'env'`. Jenkins, the
  checker and the preview word it the same.
- After a refused submit, the form opens again with what the user had
  entered, from the Back button or from the job's page, and again after a
  reload, in a sandboxed frame too, with the reason for the refusal above
  the parameter it was for. The reason shows only on the form that was
  refused: Build with Parameters, or that input step, also when two input
  steps of a build wait at once with parameters of one name. Before, it
  opened with
  the default. A value entered in the JSON field
  comes back as well, and a text there that is not JSON comes back as typed
  in the JSON field. The page keeps the submitted value in the browser's
  `sessionStorage` until the form loads without a refusal, one entry per
  form, so Build, an input step and Rebuild never restore each other's
  value for a parameter of the same name. Every page
  with a form or panel removes what other jobs' forms kept there before any
  form or panel code runs.
- Forms also mount in the in-page Build dialog of Jenkins's "New job page"
  experiment, where Jenkins loads a page's scripts as classic scripts.
- Single-file forms and panels: `html` may hold the whole form or panel.
  The controller splits one `<script type="module">` into the module and
  every `<style>` into the CSS, and refuses classic or `src` scripts, two
  modules, inline event handlers and CDATA sections with the reason.
- `formFrom: '<folder>'` keeps the form in the repository (`form.mjs`,
  `form.html`, `form.css`, `schema.json`, `default.json`, all optional).
  Jenkins reads the folder from the branch head of a multibranch branch job
  or a *Pipeline script from SCM* job, through the SCM API on the
  controller, so a push shows up on the next page load after a 10-second
  cache, without a build. A pull request from an author the source does
  not trust reads the folder from the trusted revision, as Pipeline does for
  its Jenkinsfile. Values are validated against the committed
  `schema.json`. Other job types and the `input` step show the reason and the
  JSON field.
- A GET of `job/<name>/api/json` never reads the repository for a `formFrom`
  default and keeps listing the parameter while the repository is down. It
  shows the default as the form or a build last read it, or `{}`.
- The Rebuild plugin's form shows a `formFrom` form with the old build's
  value and checks what it submits against the committed `schema.json`.
- When the 10-second `formFrom` cache expires, a multibranch branch job asks
  the source only for the branch head and reads the files again when it
  moved: 2 SCM API calls where a folder with all five files cost 14.

#### Data providers

- `jenkinsRuns`: recent builds of a readable job; with `parameter`, each run's
  past value of a build-ui parameter, never passwords or other parameters.
- `gitRefs`: branches and tags of the repositories a job uses, with glob
  filters, a `repository` glob that picks one of the job's remotes, a
  case-insensitive `search`, newest-version-first sorting, and `offset` and
  `limit` with a `total` count for paging. The `x-git-ref` schema keyword
  makes the controller reject refs that do not exist, and `x-git-repository`
  limits that check to matching remotes. Remote URLs reach the browser
  without a user or token. A remote that cannot be listed says why in
  plain words: authentication failed, unknown host, could not connect or
  not a Git repository, and says when the remote's credential is missing
  or not usable by the job's builds, without naming it. Needs the Git
  plugin, and says so when it is missing, and Build
  permission. A test compares its lists with Git Parameter's for
  equivalent settings; docs/data-providers.md lists where they differ.
- Works next to Git Parameter and Active Choices on one form, and after a
  job is renamed or moved into a folder (tested).
- `argoCdApp` (experimental: it may change or be removed in a later
  release): health, sync state, revision and images of an ArgoCD
  application, from servers an admin configures under Manage Jenkins » System
  » Build UI or with Configuration as Code (`unclassified.buildUi`).
- HTTP data sources an admin configures under the same settings or in
  JCasC: a URL template whose `{placeholders}` the form fills, `GET` or a
  JSON `POST` body (for GraphQL), a *Secret text*, *Username with password*
  or *Certificate* credential, argument patterns, and a projection that
  keeps only the listed fields, from one object, from a list inside the
  answer or from an answer that is itself a list. Kubernetes, Prometheus or
  an internal API connect without a plugin release.
- Two data sources with one ID, or two ArgoCD servers with one name, are
  refused on the settings page. Configuration as Code logs a WARNING for
  them, and the first answers.
- At each start, once the jobs are loaded, the log has one WARNING for each
  data source or ArgoCD server whose saved settings cannot work: an invalid
  URL template or body, a credential that is missing, or a *Visible to*
  that names no folder or job. The line never holds the URL.
- *Visible to* on a data source or an ArgoCD server: the name of a folder or
  job whose readers alone may query it. For everyone else it answers as if
  it were not configured. Empty keeps it open to everyone with Overall/Read.
- The settings page checks a source while an admin fills it in. Plain
  `http:` gets the clear-text warning only when the source sends a
  credential, a pattern that does not compile comes with the regular
  expression's error, and a wrong line with its number and the form a line
  takes. An ArgoCD server without a name is flagged.
- `ui.query('dataSources')` lists what the viewer can query, so a form shows
  live data where it is configured and stays quiet elsewhere.
- `ui.watch(id, args, onAnswer)` polls a provider (every 10 s by default, 5 s
  at least), waits while the page is hidden, backs off after failures and
  stops with the form. The deploy console example shows each service's live
  ArgoCD health with it.
- A query Jenkins refuses for a missing permission answers 403 with the
  reason as JSON, so a form's error line can name the permission to ask
  for.
- `ui.query` refuses the ids `.` and `..` with "unknown data provider"
  before it sends anything, so a form cannot reach another URL of the
  plugin through them.
- No provider accepts a URL from the browser, and credentials stay on the
  controller.
- `gitRefs` follows the Git plugin's rules for a checkout: it uses a
  credential only where the job's builds may use it (Authorize Project),
  and lists a repository on the controller's disk only with
  `hudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT` on.
- A slow or failing Git server or API cannot take Jenkins's request threads.
  Viewers who ask at the same moment share one call, a query waits at most
  20 seconds, and a failure is remembered for 10 seconds. At most 50
  requests wait for other servers at a time, one user or one server takes
  at most half of those places, and the next request gets HTTP 503. A Git
  listing that hangs is given up after 60 seconds, so a server that is back
  answers the next request. Checks of queued builds have a count of their
  own: at most 16 Git listings in flight, 8 for one repository, a listing
  that hangs giving its place back after 60 seconds. A queued build over
  it is not cancelled; it waits in the queue as "Waiting to check its
  parameters" and is checked again a few seconds later. Setting
  `io.jenkins.plugins.buildui.SharedCalls.maxWaiting` to 0 pauses the calls
  forms make to other servers. A build someone starts during the pause, or
  while a limit is reached, is not refused for an `x-git-ref` value nobody
  could check: it is queued, and the queue checks it like any other build.
  This holds only for the job's own `build` and `buildWithParameters`; any
  other page that takes a value, also one on the job, refuses it.
  An `input` step answered on another plugin's page, which names no job,
  refuses an `x-git-ref` or `formFrom` value, because no repository and no
  queue could check it there; the build's own page checks it as before.
- The controller log says when a data source, an ArgoCD server or a Git
  remote starts to fail (one WARNING, with the chain of causes) and when it
  works again (one INFO). A log recorder for `io.jenkins.plugins.buildui`
  at `FINE` shows the causes of each failed call; a URL in either line has
  no user name, password or query.
  One INFO names the job and the form whose code waits for approval. A
  build the queue refuses or cancels is one WARNING line, even when a
  property name in its value holds a line break.
- `gitRefs` fetches and holds branches and tags only, never a host's pull
  request refs, and its cache holds at most 200 000 refs.
- Other plugins can add providers and a `formFrom` reader, and serve
  libraries that forms on the page import:
  [`docs/extending.md`](./docs/extending.md). Every public class outside
  that API is marked internal, so a plugin that uses one fails its own build.
  The API is beta until 1.0: it may change in a 0.x release, and a plugin
  that uses it sets `<useBeta>true</useBeta>` in its POM.

#### Safety and quality

- Works with Jenkins's enforced Content Security Policy and never loosens it.
- JSON limits: 256 KiB, depth 32, 1000 items or properties; regular
  expressions in schemas run with a 50 ms budget per value, and so does a
  data source's argument pattern. A pattern that recurses too deep for a
  long value is an error in the list, not a crash. A value is one JSON
  document: text after it is refused.
- Size limits for form code: a `module`, `html` or `css` is at most 512 KiB,
  in a `uiParameter`, a `uiPanel` and a `formFrom` folder, and the panels of
  one build hold at most 1 MiB together. A larger one fails the build with
  the field, its size and the limit; the checker and the preview report the
  same. The controller keeps at most 64 MiB of form code in memory.
- Glob filters (`gitRefs`, ArgoCD `apps`) match without regular
  expressions, in time bounded by glob length times name length.
- Accessible: no axe violations in the reference and parallel-envs examples,
  a `schema-form` form, the error fallback, a form's notices and panels on a
  build page. The JSON field a form falls back to has a name for screen
  readers. Forms work with the keyboard, typing "/" included, and a field
  that takes focus scrolls clear of Jenkins's sticky Build bar; colors follow
  the Jenkins theme and meet 4.5:1 contrast, and focus keeps an outline in
  forced-colours mode (Windows High Contrast).
- A Jenkinsfile checker: `pnpm --dir js check <file>`. It warns when a
  parameter's default fails its schema, because Jenkins then refuses every
  build started without a value for that parameter, and a Pipeline build
  that reads `params` without one fails. It reports what Jenkins
  cannot compile: a field name it does not know, a missing comma between two
  fields, and JavaScript in the `${...}` of a `"..."` string. For a
  conditional schema keyword such as `if` or `oneOf` it says what to do
  instead. It warns when a form's module never mentions `setValue`, since
  that form would always submit the default. `--help` prints the usage. A
  schema error points at the line and column of its keyword. For a keyword
  it does not know, it lists the supported ones and the annotations, first
  `title` and `description`, which label a `schema-form` field. Its last
  line counts the warnings, so a reader of that line alone sees them.
- A local preview: `pnpm --dir js preview <Jenkinsfile or
  formFrom folder>` renders the forms with the plugin's own `host.js` and
  runtimes under Jenkins's enforced CSP, answers `ui.query` from a JSON file,
  shows the value with the controller's verdict, and reloads when a file
  changes. No Jenkins needed. `--help` prints the usage and the options.
  The page's heading names the Jenkinsfile or folder relative to where you
  ran the command, or by its full path when it lies outside that directory.
- The preview's verdict checks an `x-git-ref` value against the branches and
  tags of the `gitRefs` answers in its data file, as Jenkins checks it
  against the job's repository. Without such an answer it says that the
  value is accepted only if its Git refs exist, and names each one it did
  not check.
- The preview names the line of the Jenkinsfile, or of the `formFrom` file,
  for an error a form throws while it loads, on the page and in the terminal.
- The preview says what JSON dropped from a value passed to `ui.setValue`
  (`undefined`, a function, `NaN`, a `Set`, a `Map`, a `Date`), which
  Jenkins submits changed and without a word.
- The preview listens on loopback only, answers only requests addressed to
  it, refuses a POST from a page of another site, and prints text from a
  request without control characters.
- The preview's data file can answer a query late (`"$delay"`) or with an
  error (`"$error"`), so you see a form's loading and error states before it
  reaches Jenkins. The preview warns when an answer in that file for
  `jenkinsRuns`, `gitRefs`, `argoCdApp` or `dataSources` lacks a field
  Jenkins always sends, and a query for an id the file does not have asks
  whether you meant the nearest known id.
- Types for form modules (`js/types/build-ui.d.ts`) for editors, and
  `pnpm --dir js typecheck <files>`.
- The checker, the preview and the type check run in the repository that
  holds your Jenkinsfile. From the first release on, a Release carries
  `build-ui-tools.tar.gz` with its SHA-256: unpack it, run `npm ci`, and run
  the three tools with Node 22.13 or newer and no pnpm; see "In your own
  repository" in docs/tools.md.
- A Release carries `build-ui.hpi` with its SHA-256, and its notes start
  with how to install it: check the file with `sha256sum -c`, upload it
  with *Deploy Plugin*, on Jenkins 2.541.1 or newer, with the minimum
  version of each required and optional plugin. README's Install and
  docs/admin.md list the same versions, and CI fails when they drift from
  the plugin's manifest.
- Examples: a reference form, parallel environment deploys, a release form
  and a `formFrom` folder, all run by the browser test suite. They and the
  cookbook's recipes read the value with `readUiParameter`, so they need no
  other plugin. While a query
  is on its way or after it failed, they say "Loading…" or "Could not load",
  never that there is nothing. They fit a screen 320 px wide, and they show
  what is selected and where the keyboard focus is in forced colours
  (Windows High Contrast) too.
- The release example keeps a branch or tag that its list lacks, marked
  "(not in the list)". Its lists hold the newest 50 refs, and only `v*`
  tags, so for such a value it asks `gitRefs` for that name with `search`.
  Only when the repository does not have it does the form say under the
  select that Jenkins refuses it, and its review then promises no build.
  When the answer cannot say, the form says that Jenkins checks the ref when
  you build.

#### Runtimes that need eval (experimental, optional)

- `alpine3` (Alpine 3.17.6) and `vue3` (Vue 3.5.47 with its template
  compiler), off by default. An admin allows them with *Allow runtimes that
  need eval* or `unclassified.buildUi.allowEvalRuntimes`. They work only
  while Jenkins sends CSP in report-only mode. A Jenkins that enforces its
  CSP by default blocks them: weekly 2.591 and newer, and the LTS line after
  it.
- Both runtimes and the setting are experimental: they may change or be
  removed in a later release.
- While the setting is off, their forms and panels show a notice and the
  JSON field, and Jenkins never sends their code. With the setting on and CSP
  enforced, the form says its runtime needs eval and shows the JSON field.
- The checker warns about these runtimes.

#### Approval (optional)

- *Require approval of form code*, off by default: an admin approves each
  form's exact code under In-process Script Approval before Jenkins sends it
  to a browser. Until then builds keep working: a form whose schema is an
  object is drawn from the schema by `schema-form`, with a button that leads
  to the JSON field, and any other form shows its JSON field. Configuration
  as Code: `unclassified.buildUi.requireApproval`.
- Opening a form approves nothing, also for an admin on a Jenkins where
  script-security approves what admins save.

#### Sandbox (optional)

- `sandbox: true` on `uiParameter` or `uiPanel` runs the form's code in
  `<iframe sandbox="allow-scripts">`: no cookies, no Jenkins API, no access to
  the page. The code reaches Jenkins only through `ui.query`, which the page
  runs with the viewer's session. Works for build forms, `input` steps and
  panels.
- *Run all form code in a sandbox*, off by default, sandboxes every form with
  code. Configuration as Code: `unclassified.buildUi.sandboxAll`.
- With approval on, sandboxed forms still need it; an approval given only for
  the sandbox does not carry over when a Jenkinsfile drops `sandbox: true`.
- The sandbox's own scripts (the boot script and the runtimes) answer with
  an `ETag`, and a browser that still has a file gets HTTP 304 in place of
  the file. Chromium keeps no files for a sandboxed frame, so there each
  form load downloads them as before (measured in Chromium 158; Firefox and
  WebKit not measured).
- The frame gets its document through `srcdoc` and inherits the page's
  Content Security Policy. A frame with a document of its own ran no script
  in WebKit, which reads `'self'` there as the frame's opaque origin.
- Tested in Chromium, Firefox and WebKit (Playwright's builds, not Safari).
  In WebKit the frame's image requests to Jenkins carry the viewer's cookies;
  see the sandbox section of docs/reference.md.

Known limit: with approval and the sandbox off, anyone who can push a
Jenkinsfile can run JavaScript in the browser of every user who opens the
form. A sandboxed form can still show misleading content in its frame and put
data the viewer can read through `ui.query` into the submitted value. It can
also send that data out: through WebRTC, which CSP does not cover, and, while
Jenkins sends its policy report-only (the default before Jenkins 2.591),
through any request.
