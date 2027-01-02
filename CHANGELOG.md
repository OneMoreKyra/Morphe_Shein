## [1.7.0-dev.39](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.38...v1.7.0-dev.39) (2027-01-02)

### Bug Fixes

* subscribe reactive cart requests, replay captured cart index, and log CartRequest2 origin ([5ab1e48](https://github.com/OneMoreKyra/Morphe_Shein/commit/5ab1e4880ceb3840a94033b76a2b7680a7d8e31d))

## [1.7.0-dev.38](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.37...v1.7.0-dev.38) (2027-01-01)

### Bug Fixes

* run background price checks reliably without opening the app ([608c81a](https://github.com/OneMoreKyra/Morphe_Shein/commit/608c81aaeac0175c0bbb62df3192d4afb3d6bd86))

## [1.7.0-dev.37](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.36...v1.7.0-dev.37) (2026-12-30)

### Features

* the home popup is cut off before it is requested, without loading ([50e2100](https://github.com/OneMoreKyra/Morphe_Shein/commit/50e2100274a462cfb3217c58d49dd66280d7504e))

### Bug Fixes

* customer service opening when turning off shipping protection, now it is turned off in the request itself without touching the screen ([6aa8f36](https://github.com/OneMoreKyra/Morphe_Shein/commit/6aa8f36ce30a3855f1219e15919c02bcd64382ea))

## [1.7.0-dev.36](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.35...v1.7.0-dev.36) (2026-12-30)

### Bug Fixes

* the coupon tester not starting when entering checkout and the panel disappearing without showing status, now each code being tried and the final result are visible ([457229c](https://github.com/OneMoreKyra/Morphe_Shein/commit/457229c91501eeb9b9a1d842e42c08cfcaf9d0d0))

## [1.7.0-dev.35](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.34...v1.7.0-dev.35) (2026-12-30)

### Bug Fixes

* copying a product leaving two links in the clipboard history, now only the general link stays ([a7439bf](https://github.com/OneMoreKyra/Morphe_Shein/commit/a7439bf583d0e10fd4f4cf847f27acaaed791940))
* the coupon tester not showing live status in the checkout, now each code, its state and the final result are visible ([b283164](https://github.com/OneMoreKyra/Morphe_Shein/commit/b283164056ed54cf90ed9a635347b1bb9595aa70))

## [1.7.0-dev.34](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.33...v1.7.0-dev.34) (2026-12-30)

### Features

* the link sanitizer was optimized ([f07a920](https://github.com/OneMoreKyra/Morphe_Shein/commit/f07a920bd2ca74e897f92a9ecc8f4b67b754a5a6))

### Bug Fixes

* entering checkout opening the shipping protection explanation once before turning it off ([dccaae3](https://github.com/OneMoreKyra/Morphe_Shein/commit/dccaae378bea099e90b4eae636e8a79ee23991b1))
* the coupon tester not showing over the checkout when entering it ([52f4147](https://github.com/OneMoreKyra/Morphe_Shein/commit/52f414716e32be5e259a068c88fc16026950d476))

## [1.7.0-dev.33](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.32...v1.7.0-dev.33) (2026-12-30)

### Features

* coupons are now tried directly in the checkout, without opening the coupon sheet: you see the state of each code right there while it is tried ([49cf5b0](https://github.com/OneMoreKyra/Morphe_Shein/commit/49cf5b0c28f094267af0f96ac1c8cba96c481835))

### Bug Fixes

* customer service no longer opens once when entering checkout while turning off shipping protection ([b905f63](https://github.com/OneMoreKyra/Morphe_Shein/commit/b905f638e3756910025c63e423f81885cfc3dbcb))
* the double link that was copied to your clipboard when you had the link cleanup feature on ([db9c4eb](https://github.com/OneMoreKyra/Morphe_Shein/commit/db9c4eb4d1e10b36bdddf9899e595c5ceab66591))

## [1.7.0-dev.32](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.31...v1.7.0-dev.32) (2026-12-30)

### Features

* the coupon tester now shows the current state of the coupon batch it is trying for you ([4928150](https://github.com/OneMoreKyra/Morphe_Shein/commit/49281507715bdb0a51aa6e6aca6f76ec4df54b7e))

### Bug Fixes

* checkout loop that kept opening customer service after turning off shipping protection ([bf24009](https://github.com/OneMoreKyra/Morphe_Shein/commit/bf24009042a9736a91578265e636cefccb2a04c7))
* general improvements to the link cleaner ([3cd6651](https://github.com/OneMoreKyra/Morphe_Shein/commit/3cd665156f9963948c2d6967fb2dc25bbab1786b))

## [1.7.0-dev.31](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.30...v1.7.0-dev.31) (2026-12-30)

### Bug Fixes

* automatic coupons were not tried on their own when entering checkout ([e27bcd4](https://github.com/OneMoreKyra/Morphe_Shein/commit/e27bcd44efdd6e475dd4f1bc20c827e750d8ee55))
* link cleanup now copies the general product link, no longer the shortened link ([0a26a14](https://github.com/OneMoreKyra/Morphe_Shein/commit/0a26a142c7d14504b119a52cad4fe1e4cb4af6a0))

## [1.7.0-dev.30](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.29...v1.7.0-dev.30) (2026-12-30)

### Features

* automatic coupons are now tried directly at checkout, without you having to open the coupon page yourself ([9a1fa81](https://github.com/OneMoreKyra/Morphe_Shein/commit/9a1fa816757e3bc61154916718822962ee928c17))
* Link cleanup: copying a product copies only the general product link, without the title, without the promotional text and without the shortened tracking link ([a8bffc6](https://github.com/OneMoreKyra/Morphe_Shein/commit/a8bffc6d1136689658dc8ad3a4afa38f6e7bed26))

## [1.7.0-dev.29](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.28...v1.7.0-dev.29) (2026-12-30)

### Bug Fixes

* fixed a bug in the background price check that kept it from running ([68bb4ce](https://github.com/OneMoreKyra/Morphe_Shein/commit/68bb4ce3fc0d127dd37ee6894bba2087b90397c2))
* minor interface fixes ([707f973](https://github.com/OneMoreKyra/Morphe_Shein/commit/707f9732b4d8419368820a995a66ec7563a54b42))

## [1.7.0-dev.28](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.27...v1.7.0-dev.28) (2026-12-29)

### Features

* improvements to your cart price history check ([52ee8d9](https://github.com/OneMoreKyra/Morphe_Shein/commit/52ee8d93b20d6dbd3db3a5dc7d29741b6acb0328))

## [1.7.0-dev.27](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.26...v1.7.0-dev.27) (2026-12-29)

### Bug Fixes

* fixed the location of the history button inside the cart ([8b75c52](https://github.com/OneMoreKyra/Morphe_Shein/commit/8b75c52a3c1d4c27ef1e65de852d40c5c73c056c))
* tried to fix the history list not showing every cart item for the who-knows-how-many-th time, this is getting less funny ([b232571](https://github.com/OneMoreKyra/Morphe_Shein/commit/b232571546a1998cc9526e104a308683495a729a))

## [1.7.0-dev.26](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.25...v1.7.0-dev.26) (2026-12-29)

### Features

* new history button at the top of the cart: opens the list of items in your cart ([4d84232](https://github.com/OneMoreKyra/Morphe_Shein/commit/4d842328c333596d6ee7baa9e24f418daf3e9df1))

## [1.7.0-dev.25](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.24...v1.7.0-dev.25) (2026-12-29)

### Bug Fixes

* shipping protection opened its explanation instead of turning off, again ([2b41e58](https://github.com/OneMoreKyra/Morphe_Shein/commit/2b41e58321befee8827e17cf406520db61036dda))
* tried to fix the history button not showing on every cart item again, lol ([b7e454b](https://github.com/OneMoreKyra/Morphe_Shein/commit/b7e454bf58fcec7f23bd017c2929732f8f4fb09e))

## [1.7.0-dev.24](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.23...v1.7.0-dev.24) (2026-12-29)

### Features

* in-app settings now use the same sections as the patcher ([eff5fea](https://github.com/OneMoreKyra/Morphe_Shein/commit/eff5fea07e023b6a152b79a653cab07f3f247092))

### Bug Fixes

* back gesture on the history page closed the app instead of returning to the cart ([f9e245f](https://github.com/OneMoreKyra/Morphe_Shein/commit/f9e245f41a49d32f38aa220398f531971675d187))
* history button was not showing on every cart product ([d430467](https://github.com/OneMoreKyra/Morphe_Shein/commit/d43046771d7c5853e1a28ed466787212f26dfb9f))
* shipping protection opened its explanation instead of turning off ([9470ac3](https://github.com/OneMoreKyra/Morphe_Shein/commit/9470ac30338a6f6aad6b830b779a456510e25605))

## [1.7.0-dev.23](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.22...v1.7.0-dev.23) (2026-12-29)

### Features

* patches are grouped under Privacidad and Personalización sections ([d7ee43f](https://github.com/OneMoreKyra/Morphe_Shein/commit/d7ee43f839d01fea9dac9f59c69eff6a84628f42))

### Bug Fixes

* price history link shows on every cart product and stays off the history page ([4d99b14](https://github.com/OneMoreKyra/Morphe_Shein/commit/4d99b1446817928d6e9dfef1e74c5681634ae290))

## [1.7.0-dev.22](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.21...v1.7.0-dev.22) (2026-12-29)

### Features

* patches are grouped into sections in the patcher ([273230e](https://github.com/OneMoreKyra/Morphe_Shein/commit/273230ea6f09ba9fc0788c53f0319566fe6f4752))

### Bug Fixes

* price history link shows on every cart product, national and international ([c5bee46](https://github.com/OneMoreKyra/Morphe_Shein/commit/c5bee4610160f92256c0035f09c3874ad2b3023d))
* shipping protection is reliably off by default at checkout ([c03fa2f](https://github.com/OneMoreKyra/Morphe_Shein/commit/c03fa2f20fa74ea824906730df2bd2d6be0f09a8))

## [1.7.0-dev.21](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.20...v1.7.0-dev.21) (2026-12-29)

### Bug Fixes

* battery wording is neutral for every phone ([9b8927a](https://github.com/OneMoreKyra/Morphe_Shein/commit/9b8927a136d8427e28b6aadb05395a4b52f45e81))
* cart products never disappear and history link stays glued to its row ([0c9fad5](https://github.com/OneMoreKyra/Morphe_Shein/commit/0c9fad5f3820aa90a2501ea55955ffb5de25cf89))

## [1.7.0-dev.20](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.19...v1.7.0-dev.20) (2026-12-29)

### Bug Fixes

* dog nursery patch is no longer offered in the patcher ([33efe4f](https://github.com/OneMoreKyra/Morphe_Shein/commit/33efe4fcf174cbffd03a4ef030199d468509030f))

## [1.7.0-dev.19](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.18...v1.7.0-dev.19) (2026-12-29)

### Features

* background cart price tracking with customizable alerts ([cc5cc10](https://github.com/OneMoreKyra/Morphe_Shein/commit/cc5cc1069f52f8f33139ff1cc432464ec1721b75))

### Bug Fixes

* dog nursery is fully disabled and locked off ([2a3b887](https://github.com/OneMoreKyra/Morphe_Shein/commit/2a3b8874a271ace4be8aa964e91021b9a288f060))
* price history link is anchored inside each cart row ([4539919](https://github.com/OneMoreKyra/Morphe_Shein/commit/45399194e54c3cca9920eef1773e8e00898e8edb))

## [1.7.0-dev.18](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.17...v1.7.0-dev.18) (2026-12-26)

### Bug Fixes

* error log never records your address ([77441a8](https://github.com/OneMoreKyra/Morphe_Shein/commit/77441a8cb2316c76334bce19f770b337b682e0fc))
* price history button appears on each cart item ([d9136a6](https://github.com/OneMoreKyra/Morphe_Shein/commit/d9136a676ad076b76a95b0d62abb7eaf5e962303))
* product pages you open are never auto-closed ([ccb0327](https://github.com/OneMoreKyra/Morphe_Shein/commit/ccb0327cf81ce4148beacd9c6fff2a84f36f5f28))
* profile cleanup stays on your profile, never your cart ([8d71536](https://github.com/OneMoreKyra/Morphe_Shein/commit/8d71536f2edc578f0e84a842d7659211c72aa4d4))

## [1.7.0-dev.17](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.16...v1.7.0-dev.17) (2026-12-26)

### Features

* individual price history page styled like SHEIN ([621c5b1](https://github.com/OneMoreKyra/Morphe_Shein/commit/621c5b1f75a9c06beeda29872d4eee9b996176a6))
* price history button on each cart item ([c59bd90](https://github.com/OneMoreKyra/Morphe_Shein/commit/c59bd9094459de57c7a02ac61038664a5db21d76))

### Bug Fixes

* price history only tracks real cart products ([582085d](https://github.com/OneMoreKyra/Morphe_Shein/commit/582085d9f7ab57244163073c0221f3d46feae4d5))

## [1.7.0-dev.16](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.15...v1.7.0-dev.16) (2026-12-26)

### Features

* cart price history with chart and statistics ([9ce8258](https://github.com/OneMoreKyra/Morphe_Shein/commit/9ce8258406a06fcef5a2e4745c0513c2d79152e2))
* leave checkout without the free-shipping popup ([5357496](https://github.com/OneMoreKyra/Morphe_Shein/commit/5357496818617f1eda233e59e7e4ca74c5eb6f54))
* shipping protection starts unchecked at checkout ([0816b2f](https://github.com/OneMoreKyra/Morphe_Shein/commit/0816b2f19788eb4a1b06a2985b3e09947c8ff372))

## [1.7.0-dev.15](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.14...v1.7.0-dev.15) (2026-12-26)

### Features

* no telemetry stops third-party tracking ([997d6c5](https://github.com/OneMoreKyra/Morphe_Shein/commit/997d6c528615e6abafe71a86834fe1b12cd1e8f0))

### Bug Fixes

* dog nursery waits out reward popups instead of leaving ([68323a7](https://github.com/OneMoreKyra/Morphe_Shein/commit/68323a7aa0644a2fac18202e38defbba5e09289a))
* profile menu reconciles in one pass and is marked unstable ([84e0c2b](https://github.com/OneMoreKyra/Morphe_Shein/commit/84e0c2b15a4e455c82f13f8b2f007611506b93fc))

## [1.7.0-dev.14](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.13...v1.7.0-dev.14) (2026-12-26)

### Features

* dog nursery can run on a schedule in the background ([65a803b](https://github.com/OneMoreKyra/Morphe_Shein/commit/65a803bf0a30ac1856eef02d30ec009414816e0e))

### Bug Fixes

* dog nursery stops feeding once the goal is complete ([553cf84](https://github.com/OneMoreKyra/Morphe_Shein/commit/553cf8461a642ea7b48964929aa7b8ed279f6c73))
* promoted floor is recognised and actually removed from your profile ([508e2e3](https://github.com/OneMoreKyra/Morphe_Shein/commit/508e2e3ae209a6549568defa268b6998f86b9d8b))

## [1.7.0-dev.13](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.12...v1.7.0-dev.13) (2026-12-26)

### Bug Fixes

* dog nursery discovers actions by meaning, including new popups ([891ac73](https://github.com/OneMoreKyra/Morphe_Shein/commit/891ac7305c950b1ec48db213843ac49a4be4a64e))
* hidden sections stay collapsed wherever SHEIN rebinds them ([6a5728b](https://github.com/OneMoreKyra/Morphe_Shein/commit/6a5728be48c2a3a36b26c38bcecc3f61ecb08c4e))
* promoted products are recognised dynamically wherever they appear ([bf5cd4b](https://github.com/OneMoreKyra/Morphe_Shein/commit/bf5cd4b2e92da02ecb15d9dcb7275094450f7a31))

## [1.7.0-dev.12](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.11...v1.7.0-dev.12) (2026-12-26)

### Bug Fixes

* dog nursery closes the quiz popup instead of guessing picture answers ([765a3c7](https://github.com/OneMoreKyra/Morphe_Shein/commit/765a3c792d96adb6cf576ca27fd399da4c8abec2))
* dog nursery reads the one-more-feed goal correctly ([196a344](https://github.com/OneMoreKyra/Morphe_Shein/commit/196a34401037e81c01aa2f0e133a089f49e2317a))
* promoted feed is found by list content, not adapter name ([3a1013f](https://github.com/OneMoreKyra/Morphe_Shein/commit/3a1013fc8262a67d3c97338ae1d1d363243b83ad))

## [1.7.0-dev.11](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.10...v1.7.0-dev.11) (2026-12-26)

### Bug Fixes

* dog nursery waits for loading and only taps exact care buttons ([b0c11c1](https://github.com/OneMoreKyra/Morphe_Shein/commit/b0c11c1e5753dad4595f3a64ceed5265b45b888a))
* hidden profile sections collapse their holder so no blank gap remains ([39bd447](https://github.com/OneMoreKyra/Morphe_Shein/commit/39bd4478521c75fa33d2a1872b3922171b9bbfdb))
* promoted feed is removed from the real profile list and stays removed ([65875cd](https://github.com/OneMoreKyra/Morphe_Shein/commit/65875cdb78f0b7c0ecd75785c4f51f9bf9b90a54))

## [1.7.0-dev.10](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.9...v1.7.0-dev.10) (2026-12-26)

### Features

* dog nursery handles its popups and collects every reward ([a9cae79](https://github.com/OneMoreKyra/Morphe_Shein/commit/a9cae79a39dce0f141c73c184d1fa928e7ff55e6))

### Bug Fixes

* hidden profile sections leave no blank space behind ([c01756f](https://github.com/OneMoreKyra/Morphe_Shein/commit/c01756f5906c7371cb5a719894c41d2791f3e097))
* promoted feed on your profile is found and removed again ([4bc4b28](https://github.com/OneMoreKyra/Morphe_Shein/commit/4bc4b28d545d0b802bdd4166541fd85bf70f1a00))

## [1.7.0-dev.9](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.8...v1.7.0-dev.9) (2026-12-26)

### Bug Fixes

* dog nursery feeding uses a real tap so your puppy actually eats ([feef7bb](https://github.com/OneMoreKyra/Morphe_Shein/commit/feef7bbe3f1d0a702e350af82323778af7c92666))
* hidden sections leave no blank band behind ([28999bf](https://github.com/OneMoreKyra/Morphe_Shein/commit/28999bfd3dfe04a6025720338559400d99d0fff2))
* promoted feed on your profile is removed instead of refreshing forever ([7aaa67f](https://github.com/OneMoreKyra/Morphe_Shein/commit/7aaa67f14fbd6cc6369075ae4c4b41a30424f1cc))

## [1.7.0-dev.8](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.7...v1.7.0-dev.8) (2026-12-26)

### Bug Fixes

* dog nursery no longer shifts the screen or traps you inside ([2501f67](https://github.com/OneMoreKyra/Morphe_Shein/commit/2501f67b57ba5cc77a2248bdba721c39ff73ceb2))
* hidden sections collapse so the next one fills the space ([62084ca](https://github.com/OneMoreKyra/Morphe_Shein/commit/62084ca49ea0a9b357f5d25ccb616913fad7f39d))
* promoted products on your profile stay hidden without refreshing the tab ([3134a09](https://github.com/OneMoreKyra/Morphe_Shein/commit/3134a099e8606c6927fa957ea9e8241a9782440d))

## [1.7.0-dev.7](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.6...v1.7.0-dev.7) (2026-12-26)

### Bug Fixes

* dog nursery claims today's reward and feeds your puppy ([ef61593](https://github.com/OneMoreKyra/Morphe_Shein/commit/ef6159390ae415a750c7873cf43176acf5c39434))
* error log no longer records itself as a popup ([8fe588c](https://github.com/OneMoreKyra/Morphe_Shein/commit/8fe588c507930570ae5348e41e5ce4a9d4cdadb1))
* keep your profile sections visible instead of blanking the tab ([9ca8b1f](https://github.com/OneMoreKyra/Morphe_Shein/commit/9ca8b1f341cd615d3d337be35c2595d608f3ec5d))

## [1.7.0-dev.6](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.5...v1.7.0-dev.6) (2026-12-26)

### Features

* cart and checkout offer sheets, dog nursery care, automation and errors tabs ([e5437af](https://github.com/OneMoreKyra/Morphe_Shein/commit/e5437afd81c4047022da6aaf6f9d362322818e54))

## [1.7.0-dev.5](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.4...v1.7.0-dev.5) (2026-12-26)

### Bug Fixes

* close promotional popups wherever they appear ([4cd1c1f](https://github.com/OneMoreKyra/Morphe_Shein/commit/4cd1c1fce8ce5c2baedafc63dfa31c2117d0db9a))

## [1.7.0-dev.4](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.3...v1.7.0-dev.4) (2026-12-22)

### Features

* customize single buttons and hide the email banner and promoted products ([5e53ed4](https://github.com/OneMoreKyra/Morphe_Shein/commit/5e53ed4fcac59c4bce213e829c5f649111d9411b))

## [1.7.0-dev.3](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.2...v1.7.0-dev.3) (2026-12-22)

### Features

* make the customize editor cleaner and easier to use ([9df014e](https://github.com/OneMoreKyra/Morphe_Shein/commit/9df014e190100173c95a561b469dd43a13cecb93))

## [1.7.0-dev.2](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.7.0-dev.1...v1.7.0-dev.2) (2026-12-22)

### Bug Fixes

* fix section capture and automatically capture missing screenshots ([63763d3](https://github.com/OneMoreKyra/Morphe_Shein/commit/63763d3bec884e91a9db08491063e31d8a4faf9a))

## [1.7.0-dev.1](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.6.0...v1.7.0-dev.1) (2026-12-22)

### Features

* customize the home and profile screens by hiding and reordering sections ([571600e](https://github.com/OneMoreKyra/Morphe_Shein/commit/571600ebe21ee0aa46c9da48a15523941fadf4f4))

### Bug Fixes

* make the new customize patch pass the build checks ([7bb4519](https://github.com/OneMoreKyra/Morphe_Shein/commit/7bb4519adf7a9bff443136c2b94834fda0427195))

## [1.6.0](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.5.0...v1.6.0) (2026-12-22)

### Features

* status messages are now off by default and each setting shows what it affects in the app ([800f9b5](https://github.com/OneMoreKyra/Morphe_Shein/commit/800f9b584a70a6190c76d09aebad776bb2abfbac))

## [1.5.0](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.4.0...v1.5.0) (2026-12-22)

### Features

* gift box rewards are claimed quietly without showing the popup ([c4dd771](https://github.com/OneMoreKyra/Morphe_Shein/commit/c4dd771d8528cd2bca3c0136d1518018ef2d9015))

## [1.4.0](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.3.0...v1.4.0) (2026-12-22)

### Features

* you can now change or turn off the wait between coupon tries in settings ([119b187](https://github.com/OneMoreKyra/Morphe_Shein/commit/119b187d30d786924dd7ce666bafa7de2b20c7c3))

### Bug Fixes

* coupon results now only count as applied when they really improve your saving ([a6f63e4](https://github.com/OneMoreKyra/Morphe_Shein/commit/a6f63e41cf583adb12f3fd0478d9021ef893dfdf))

## [1.3.0](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.2.1...v1.3.0) (2026-12-22)

### Features

* coupons being tried are now shown in the coupon sheet ([0b53057](https://github.com/OneMoreKyra/Morphe_Shein/commit/0b5305751d53cde62d3c8bd01b1881e1778d1525))
* settings are now organized in sections, with a switch for each kind of status message ([4084093](https://github.com/OneMoreKyra/Morphe_Shein/commit/4084093582aa7c5ad9b8d9070622093778b88f78))

### Bug Fixes

* the settings button now only appears in Settings ([51cffa1](https://github.com/OneMoreKyra/Morphe_Shein/commit/51cffa16d1bc628b2e92a0e3222aff694c58ca41))

## [1.2.1](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.2.0...v1.2.1) (2026-12-22)

### Bug Fixes

* **release:** sign automatic release commits as OneMoreKyra ([812fe18](https://github.com/OneMoreKyra/Morphe_Shein/commit/812fe185c05ea2128323edb60726e13ca9fee328))

## [1.2.0](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.1.0...v1.2.0) (2026-12-22)

### Features

* **settings:** open mod settings in its own SHEIN-styled screen ([bb09c8b](https://github.com/OneMoreKyra/Morphe_Shein/commit/bb09c8bf6d0a2cb904d184b9ab75ab9784ac3ab4))

### Documentation

* **readme:** show each patch in its own card ([980a39b](https://github.com/OneMoreKyra/Morphe_Shein/commit/980a39b17a253c310d3e561fbe2b43b07cf393d2))

### Release

* **commits:** sign automatic release commits as OneMoreKyra ([878f739](https://github.com/OneMoreKyra/Morphe_Shein/commit/878f7397869118572e4b4d9ee34288c4b927ba0c))

## [1.1.0](https://github.com/OneMoreKyra/Morphe_Shein/compare/v1.0.0...v1.1.0) (2026-12-22)

### Features

* automatic coupons, daily rewards, cleaner home and in-app settings ([e279632](https://github.com/OneMoreKyra/Morphe_Shein/commit/e279632c4d7ebaeaee64b1876b9c2d766b502844))

### Bug Fixes

* add extension AndroidManifest so CI can build the extension ([dca5a02](https://github.com/OneMoreKyra/Morphe_Shein/commit/dca5a020bb9d510d6241670bb87b77e9f6b10aad))

## 1.0.0 (2026-12-22)

### Features

* Add SHEIN 15.0.1 patches ([fae57ad](https://github.com/OneMoreKyra/Morphe_Shein/commit/fae57ad2fb3bcb0550ecc9a5574e994f56dc58e6))

### Bug Fixes

* Add gradlew delegating to CI Gradle ([7aae351](https://github.com/OneMoreKyra/Morphe_Shein/commit/7aae351c57165d0f0ccf16c39ff030b8b47bc0eb))
* Add package-lock.json for CI cache ([88d83ef](https://github.com/OneMoreKyra/Morphe_Shein/commit/88d83ef28ee6992b326c57f460c48d6dc014f116))
* Add smali version catalog entry ([0e4245b](https://github.com/OneMoreKyra/Morphe_Shein/commit/0e4245b30cb7e8d595ffe7681218f473752d9cb9))
* Build patches without Gradle wrapper in CI ([781723f](https://github.com/OneMoreKyra/Morphe_Shein/commit/781723f4cfabd1bd1f41660e4cf5e6d315f58b20))
* Retry release build ([7b6d497](https://github.com/OneMoreKyra/Morphe_Shein/commit/7b6d497f85cf01df45aeb99691cdb74a97b7b566))

# Changelog
