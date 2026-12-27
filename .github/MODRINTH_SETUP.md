# Modrinth Auto-Deploy Setup Guide

This guide explains how to configure automatic deployment from GitHub Actions to Modrinth.

## 📋 Required Configuration

### 1. Create a Modrinth Project

1. Create an account on [Modrinth](https://modrinth.com)
2. Create a new project
3. Note the project ID (for example, `best-auction`)

### 2. Obtain a Modrinth API Token

1. Visit [Modrinth Settings](https://modrinth.com/settings/pats)
2. Click “Create a PAT”
3. Grant the following permissions:
   - `CREATE_VERSION` - Create new versions
   - `EDIT_DETAILS` - Edit project details
4. Copy the generated token

### 3. Configure GitHub Secrets

Set both `MODRINTH_PAT` and `MODRINTH_PROJECT_ID` under Settings > Secrets and variables > Actions in the repository that runs the workflow.

The [release workflow](workflows/release.yml) targets Paper 1.21.10 on Java 21. It builds the version from the pushed tag and uses the same shaded JAR for GitHub and Modrinth.

## 🚀 Deployment Steps

### Automatic Deployment
Pushing a `v` tag deploys automatically. A tag such as `v1.0.0` creates a stable release.
Hyphenated prerelease tags such as `v1.0.0-rc.1` create GitHub prereleases and use
Modrinth’s beta channel. Alpha, dev and snapshot tags use the alpha channel.
Build metadata after `+` does not change the channel.

```bash
# Example: Release version 1.0.0
git tag v1.0.0
git push origin v1.0.0
```

### Manual Checklist

Before deploying, check the following:

- [ ] The tag specifies the intended version and release channel
- [ ] The information in `plugin.yml` is up to date
- [ ] Documentation is updated
- [ ] The build and tests pass (`./gradlew clean build`)

## 📝 Modrinth Project Settings

### Project Information
- **Name**: Best Auction
- **Description**: Complete auction house plugin for Minecraft servers
- **Categories**: Economy, Utility
- **License**: MIT
- **Issues URL**: `https://github.com/0x48lab/best_auction/issues`
- **Source URL**: `https://github.com/0x48lab/best_auction`
- **Wiki URL**: `https://github.com/0x48lab/best_auction/blob/main/PLUGIN_DOCUMENTATION.md`

### Gallery Images
Recommended screenshots:
- Main auction house GUI
- Bidding screen
- Configuration file example

## 🔧 Troubleshooting

### Common Problems

**1. Deployment Fails**
- Check that the Modrinth API token is configured correctly
- Check that the project ID is correct
- Check that permissions are configured appropriately

**2. JAR File Not Found**
- Check that the Gradle build succeeded
- Check that the file path is correct (`build/libs/`)

**3. Duplicate Version**
- Check that the same version number has not been deployed more than once
- Check that the tag is set correctly

### Checking Logs

You can find error details in the GitHub Actions execution logs:
1. Open the “Actions” tab in the GitHub repository
2. Click the failed workflow
3. Check the logs for the “deploy” job

## 📊 Metrics

After deployment, check the following metrics:
- Download count
- Project follower count
- Usage by version

You can find this information in the Modrinth project dashboard.

## 🔄 Update Cycle

Recommended update cycle:
- **Patch release** (v1.0.1): Bug fixes
- **Minor release** (v1.1.0): New features
- **Major release** (v2.0.0): Breaking changes

Provide an appropriate changelog with each release so users clearly understand the changes.