#!/usr/bin/env bash
set -Eeuo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../../frontend/src"
# Pair this wiring check with StarterInstallsTests and MarketplacePage.logic.test.ts.
grep -Fq 'starterCatalogForDiscover(apps.map(' pages/MarketplacePage/MarketplacePage.tsx
grep -Fq 'starterIds.has(view.application.id)' pages/MarketplacePage/MarketplacePage.tsx
grep -Fq 'openAppDetails' pages/MarketplacePage/MarketplacePage.tsx
grep -Fq '<StarterApps />' pages/MarketplacePage/MarketplaceAppList.tsx
grep -Fq '<StarterReview revision="initial" ids={selected.map(app => app.id)}' pages/OnboardingPage/OnboardingWizard.tsx
grep -Fq 'DiscoverAPIClient.starterPreview(id)' components/autark-os/StarterApps.tsx
grep -Fq 'preview?.valid && preview.planId' components/autark-os/StarterApps.tsx
grep -Fq 'DiscoverAPIClient.approveStarters(revision, choices)' components/autark-os/StarterApps.tsx
grep -Fq 'ids={status.pending} revision={status.revision}' components/autark-os/StarterApps.tsx
