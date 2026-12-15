#if !defined INCLUDE_SETTINGS
#define INCLUDE_SETTINGS





//--// GI & AO //-------------------------------------------------------------//

#define GI_ENABLED // Indirect lighting from sunlight.
//#define GI_RENDER_RESOLUTION 0.5 // [0.1 0.2 0.3 0.4 0.5]
#define GI_SAMPLES 16 // [4 8 12 16 20 24 32 48 64 96 128 256]
#define GI_RADIUS 30 // [2 4 6 8 10 15 20 25 30 35 40 45 50 60 70 80 90 100 120 150 170 200 250 300 500]
#define GI_BRIGHTNESS 1.0 // [0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.6 1.8 2.0 2.5 3.0 5.0 7.0 10.0 15.0 20.0 30.0 40.0 50.0 70.0 100.0]

#if defined IS_NETHER
	#undef GI_ENABLED

#endif

#define SSAO_ENABLED // Screen space ambient occlusion.
#define SSAO_SAMPLES 6 // [1 2 3 4 5 6 7 8 9 10 12 16 18 20 22 24 26 28 30 32 48 64]
#define SSAO_STRENGTH 1.0 // [0.05 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.7 2.0 2.5 3.0 4.0 5.0 7.0 10.0]

//--// Atmospherics //--------------------------------------------------------//

const ivec2 skyCaptureRes = ivec2(255, 256);

#define TEMPORAL_UPSCALING 2 // [2 3 4]
#define MAX_BLENDED_FRAMES 40.0 // [8.0 12.0 16.0 20.0 24.0 28.0 32.0 36.0 40.0 48.0 56.0 64.0 72.0 80.0 96.0 112.0 128.0 144.0 160.0 192.0 224.0 256.0]

#define PLANAR_CLOUDS
#define VOLUMETRIC_CLOUDS

#define CIRRUS_CLOUDS 1 // [0 1 2]
#define CIRROCUMULUS_CLOUDS

#define CLOUDS_SPEED 1 // [0 1 2 3 4 5 6 7 8 9 10 15 20 25 30 40 50 60 70 80 90 100 120 150 170 200]
#define minTransmittance 0.05

//#define CLOUDS_SHADOW

#define PC_SHADOW
#define VC_SHADOW

#ifndef PLANAR_CLOUDS
	#undef PC_SHADOW

#endif
#ifndef VOLUMETRIC_CLOUDS
	#undef VC_SHADOW

#endif

#if !defined PC_SHADOW && !defined VC_SHADOW
	#undef CLOUDS_SHADOW

#endif

#define CLOUDS_WEATHER

#define STARS_INTENSITY 0.1  // [0.0 0.01 0.02 0.03 0.04 0.05 0.06 0.07 0.08 0.09 0.1 0.15 0.2 0.25 0.3 0.35 0.4 0.45 0.5 0.55 0.6 0.65 0.7 0.75 0.8 0.85 0.9 0.95 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0]
#define STARS_COVERAGE  0.15 // [0.0 0.01 0.02 0.03 0.04 0.05 0.06 0.07 0.08 0.09 0.1 0.15 0.2 0.25 0.3 0.35 0.4 0.45 0.5 0.55 0.6 0.65 0.7 0.75 0.8 0.85 0.9 0.95 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0]

#define LAND_ATMOSPHERIC_SCATTERING

#define VOLUMETRIC_FOG
#define VOLUMETRIC_LIGHT
#define UW_VOLUMETRIC_LIGHT

#if defined VOLUMETRIC_FOG || defined VOLUMETRIC_LIGHT
	#undef LAND_ATMOSPHERIC_SCATTERING

#endif

#define FOG_TYPE 2 // [0 1 2 3]

//--// Shadows //-------------------------------------------------------------//

#define SHADOW_MAP_BIAS	0.9 // [0.0 0.1 0.7 0.75 0.8 0.85 0.9 0.95 1.0]

#define COLORED_SHADOWS // Colored shadows from stained glass.

#define SCREEN_SPACE_SHADOWS

#define SHADOW_BACKFACE_CULLING

//#define DH_SHADOW

#ifdef DH_SHADOW

#endif

//--// Lighting //------------------------------------------------------------//

#define SUNLIGHT_INTENSITY 1.0 // Intensity of sunlight. [0.0 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0]
#define SKYLIGHT_INTENSITY 1.0	// Intensity of skylight. [0.0 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0]
#define NIGHT_BRIGHTNESS 0.0005 // [0.0 0.00005 0.00007 0.0001 0.0002 0.0003 0.0005 0.0006 0.0007 0.0008 0.0009 0.001 0.0015 0.002 0.0025 0.003 0.004 0.005 0.006 0.007 0.01 0.05 1.0]

#define TORCHLIGHT_BRIGHTNESS 1.0 // Brightness of torch light. [0.5 1.0 2.0 3.0 4.0 5.0 7.0 10.0]
#define TORCHLIGHT_COLOR_TEMPERATURE 3000 // Color temperature of torch light in Kelvin. [1000 1500 2000 2300 2500 3000 3400 3500 4000 4500 5000 5500 6000]

#define HELD_TORCHLIGHT // Holding an item with a light value will cast light into the scene when this is enabled. 
#define HELDLIGHT_BRIGHTNESS 1.0 // Brightness of held torch light. [0.0 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.2 1.5 1.7 2.0 2.5 3.0 3.5 4.0 4.5 5.0 7.0 10.0]

#define BASIC_BRIGHTNESS 0.0005 // [0.0 0.00001 0.000015 0.00002 0.00003 0.00005 0.0001 0.0002 0.0003 0.0005 0.0006 0.0007 0.0008 0.0009 0.001 0.0015 0.002 0.003 0.004 0.005 0.007 0.01 0.03 0.05 0.1 0.5 1.0]
#define BASIC_BRIGHTNESS_NETHER 0.06 // [0.0 0.0001 0.0002 0.0005 0.001 0.005 0.01 0.05 0.06 0.1 0.2 0.3 0.5 0.6 0.7 0.8 0.9 1.0 1.5 3.0 5.0]
#define BASIC_BRIGHTNESS_END 0.4 // [0.0 0.001 0.002 0.003 0.004 0.005 0.01 0.02 0.03 0.05 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.5 2.0 2.5 3.0 4.0 5.0 7.0 10.0]

#define SELECTION_STYLE 0 // [0 1 2 3]
#define SELECTION_GLOW
#define RAINBOW_SELECT_OUTLINE_SPEED 0.2 // [0.01 0.05 0.1 0.2 0.3 0.40 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0]
#define OUTLINE_WIDTH 3.5 // [1.0 1.5 2.0 2.5 3.0 3.5 4.0 4.5 5.0 5.5 6.0 6.5 7.0 7.5 8.0 8.5 9.0 9.5 10.0]

//--// World //---------------------------------------------------------------//

#define WATER_REFRACT_IOR 1.33 // [0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.33 1.4 1.5 1.6]
#define WATER_CAUSTICS
#define WATER_FOG_DENSITY 1.0 // [0.0 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.7 2.0 2.5 3.0 4.0 5.0 7.0 10.0]
#define WATER_WAVE_HEIGHT 1.0 // [0.0 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0 3.0 5.0 7.0 10.0]
#define WATER_WAVE_SPEED 1.0 // [0.0 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0 2.2 2.4 2.6 2.8 3.0 3.2 3.4 3.6 3.8 4.0 4.2 4.4 4.6 4.8 5.0 5.5 6.0 6.5 7.0 7.5 8.0 9.5 10.0]
#define WATER_PARALLAX

//#define WATER_PHYSICS
#define WATER_DISPLACEMENT 1.0 // [0.0 0.05 0.1 0.15 0.2 0.25 0.3 0.4 0.5 0.6 0.7 0.75 0.8 0.9 1.0 1.1 1.2 1.25 1.3 1.4 1.5 1.6 1.7 1.75 1.8 1.9 2.0 2.25 2.5 2.75 3.0 3.5 4.0 5.0]
#define WATER_RIPPLE_STRENGTH 1.0 // [0.0 0.05 0.1 0.15 0.2 0.25 0.3 0.4 0.5 0.6 0.7 0.75 0.8 0.9 1.0 1.1 1.2 1.25 1.3 1.4 1.5 1.6 1.7 1.75 1.8 1.9 2.0 2.25 2.5 2.75 3.0 3.5 4.0 5.0]
#define WATER_RIPPLE_SPEED 1.0 // [0.0 0.05 0.1 0.15 0.2 0.25 0.3 0.4 0.5 0.6 0.7 0.75 0.8 0.9 1.0 1.1 1.2 1.25 1.3 1.4 1.5 1.6 1.7 1.75 1.8 1.9 2.0 2.25 2.5 2.75 3.0 3.5 4.0 5.0]
#define WATER_WAVE_MOMENTUM 1.0 // [0.1 0.15 0.2 0.25 0.3 0.4 0.5 0.6 0.7 0.75 0.8 0.9 1.0 1.1 1.2 1.25 1.3 1.4 1.5 1.6 1.7 1.75 1.8 1.9 2.0 2.25 2.5 2.75 3.0 3.25 3.5 3.75 4.0 4.25 4.5 4.75 5.0 5.5 6.0 6.5 7.0 7.5 8.0 8.5 9.0 9.5 10.0]
#define WATER_PLAYER_STRENGTH 2.0 // [0.1 0.15 0.2 0.25 0.3 0.4 0.5 0.6 0.7 0.75 0.8 0.9 1.0 1.1 1.2 1.25 1.3 1.4 1.5 1.6 1.7 1.75 1.8 1.9 2.0 2.25 2.5 2.75 3.0 3.25 3.5 3.75 4.0 4.25 4.5 4.75 5.0 5.5 6.0 6.5 7.0 7.5 8.0 8.5 9.0 9.5 10.0]

//#define SNOW_PHYSICS
#define SNOW_STYLE 1 // [1 2]
#define SNOW_DISPLACEMENT_WIDTH 0.70 // [0.20 0.25 0.30 0.35 0.40 0.44 0.50 0.60 0.70 0.80 0.90 1.00]
#define SNOW_FOOTPRINT_DEPTH 0.15 // [0.01 0.05 0.10 0.15 0.20 0.25 0.30 0.35 0.40]
#define SNOW_TESSELLATION 64 // [2 4 6 8 10 12 16 20 24 28 32 40 48 56 64 80 96 112 128 196 256]
#define SNOW_SURFACE_NOISE
#define SNOW_SURFACE_NOISE_INTENSITY 1.0 // [0.0 0.10 0.20 0.30 0.40 0.50 0.60 0.70 0.80 0.90 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0]

#define GLASS_REFRACT_IOR 1.5 // [0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0 3.0 4.0 5.0 7.0 10.0 15.0]
#define GLASS_TEXTURE_ALPHA 1.0 // [0.0 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0 3.0 4.0 5.0 7.0 10.0]

//#define BORDER_FOG
#define BORDER_FOG_FALLOFF 5.0 // [0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0 3.0 4.0 5.0 7.0 10.0 15.0]

//#define WHITE_WORLD
#define DARK_END
#define END_STYLE 1 // [1 2]
#define END_TESSERACT_EXPOSURE 2.0 // [-5.0 -4.0 -3.0 -2.0 -1.0 0.0 1.0 2.0 3.0 4.0 5.0]

//--// Surface //-------------------------------------------------------------//

#define TEXTURE_FORMAT 0 // [0 1]
#define ANISOTROPIC_FILTER 0 // [0 2 4 8 16 32 64]

//#define NORMAL_MAP
//#define SPECULAR_MAP

//#define POROSITY

//#define MOD_BLOCK_SUPPORT

#define SPECULAR_HIGHLIGHT_BRIGHTNESS 0.6 // Brightness of specular high light. [0.0 0.01 0.02 0.05 0.07 0.1 0.15 0.2 0.25 0.3 0.35 0.4 0.45 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 2.0 2.5 3.0 4.0 5.0 7.0 10.0 15.0]

#define SUBSERFACE_SCATTERING_MODE 0 // [0 1 2]
#define SUBSERFACE_SCATTERING_STRENTGH 1.0 // Brightness of subsurface scattering. [0.0 0.01 0.02 0.05 0.1 0.15 0.2 0.25 0.3 0.35 0.4 0.45 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0 3.0 4.0 5.0 7.0 10.0 15.0]

#define ROUGH_REFLECTIONS
#define ROUGH_REFLECTIONS_THRESHOLD 0.005 // [0.0001 0.0002 0.0005 0.0007 0.001 0.002 0.005 0.007 0.01 0.02 0.05 0.07 0.1 0.2 0.5]

#define REFLECTION_FILTER

//#define PARALLAX // 3D effect for resource packs with heightmaps. Make sure Texture Resolution is set properly!
//#define TEXTURE_RESOLUTION 16 // Resolution of current resource pack. This needs to be set properly for POM! [16 32 64 128 256 512]
//#define SMOOTH_PARALLAX
#define PARALLAX_SHADOW // Self-shadowing for parallax occlusion mapping. 
//#define PARALLAX_BASED_NORMAL
#define PARALLAX_SAMPLES 60 // [10 20 30 40 50 60 70 80 90 100 120 150 200 250 300 400 500 600 700 1000]
#define PARALLAX_DEPTH 0.2 // Adjusts parallax deepness. [0.01 0.02 0.05 0.07 0.1 0.15 0.2 0.25 0.5 0.75 1.0 1.25 1.5 1.75 2.0 2.5 3.0 4.0 5.0 7.0 10.0]
#define PARALLAX_REFINEMENT
#define PARALLAX_REFINEMENT_STEPS 8 // [2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 18 24]

#ifndef NORMAL_MAP
	#undef MC_NORMAL_MAP
	//#undef PARALLAX

#endif

#ifndef SPECULAR_MAP
	#undef MC_SPECULAR_MAP

#endif

#ifndef PARALLAX
	#undef PARALLAX_SHADOW
	#undef PARALLAX_BASED_NORMAL

#endif

#define GENERAL_GRASS_FIX
//#define BUSHY_LEAVES
#define LEAF_SWAY_INTENSITY 0.2 // [0.0 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.2 1.4 1.6 1.8 2.0 2.5 3.0 4.0 5.0]
#define BUSHY_LEAVES_INTENSITY 1.4 // [0.2 0.4 0.6 0.8 1.0 1.2 1.4 1.6 1.8 2.0]
#define BUSHY_LEAVES_DETAIL 2 // [2 3 4 5 6 8 10 12 16]
#define FORCE_WET_EFFECT // Make all surfaces get wet during rain regardless of specular texture values
#define RAIN_SPLASH_EFFECT // Rain ripples/splashes on water and wet blocks.
//#define RAIN_SPLASH_BILATERAL // Bilateral filter for rain splash/ripples. When enabled, ripple texture is smoothed (no hard pixel edges) at the cost of performance.
#define ENTITY_STATUS_COLOR // Enables vanilla Minecraft entity color changing (red When hurt, creeper flashing When exploding). 
#define ENTITY_EYES_LIGHTING

//--// Post //----------------------------------------------------------------//

//--// Softraced (mod) //----------------------------------------------------//

#define SOFTRACED_ENABLED // Use the Softraced mod's voxel ray tracing for block lights, tinted shadows and global illumination (needs the Softraced mod + Iris, otherwise the normal lighting is used).
#define SR_LIGHT_SCALE 1.0 // Scales Softraced's ray-traced block light. [0.25 0.5 0.75 1.0 1.5 2.0 3.0 4.0 6.0 8.0 12.0 16.0]
#define SR_DIRECT_SAMPLES 2 // Shadow rays per pixel for block light. More = less noise, slower. [1 2 3 4]
#define SR_GI_ENABLED // Path-traced one-bounce global illumination.
#define SR_GI_DISTANCE 64 // Maximum GI ray length in blocks. [16 32 48 64 96 128]
#define SR_GI_BRIGHTNESS 1.0 // Brightness of Softraced's indirect light. [0.0 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.2 1.5 2.0 3.0 4.0 5.0]
#define SR_AMBIENT_KEEP 0.25 // How much of Derivative's flat sky ambient stays when Softraced GI is active. [0.0 0.1 0.2 0.25 0.3 0.4 0.5 0.6 0.8 1.0]
#define SR_REPLACE_GI // Turn off Derivative's shadow-map GI while Softraced is active.
#define SR_RESTIR // ReSTIR direct lighting: handles hundreds of lights cheaply (reservoir resampling + temporal/spatial reuse). Off = simple importance sampling of up to 128 lights.
#define SR_RESTIR_CANDIDATES 4 // Light candidates per pixel per frame for ReSTIR. [1 2 3 4 6 8 12 16]
#define SR_RESTIR_SPATIAL 2 // Neighbour reservoirs reused per pixel for ReSTIR. [0 1 2 3 4 6]
#define SR_RESTIR_GI // ReSTIR global illumination: reuses indirect-light samples over time/space (cleaner GI; needs ~130 MB more video memory at 1080p).
#define SR_RESTIR_GI_SPATIAL 2 // Neighbour GI samples reused per pixel. [0 1 2 3 4]
#define SR_RESTIR_DISOCC 2 // Extra wide-area reservoir samples for freshly uncovered pixels (cuts ReSTIR noise while moving). [0 1 2 3 4 6]
#define SR_GI_SHARP // Sharper global illumination (tighter denoiser), slightly noisier.
#define SR_BLOCKLIGHT_GI // Block lights (torches, lava ...) also bounce into global illumination.
#define SR_BLOCKLIGHT_GI_SAMPLES 4 // Light candidates resampled per GI bounce for blocklight GI (all lights in range are considered). [1 2 4 8 16]
#define SR_GI_NORMALMAP // GI respects normal-mapped surfaces: cosine weighting uses the mapped normal, ray origin/horizon use the geometric normal.
#define SR_DENOISE_SHADOW_WEIGHT // Denoiser keeps shadow edges crisp.
#define SR_SHADOW_WEIGHT 0.6 // How strongly shadow edges are preserved (lower = crisper, noisier). [0.2 0.3 0.4 0.6 0.8 1.2]
//#define SR_WIDE_WINDOW // 32-chunk voxel window (default 16). Needs "wideWindow": true in config/softraced.json, ~4x memory. Restart the world after changing.
#define SR_MOD_PERF_MODE 0 // Softraced mod performance mode: 0 = off (full quality), 1 = balanced, 2 = low latency (less CPU/upload work per tick, block and light changes show a little later). [0 1 2]
#define SR_MOD_TRACE_RADIUS 256 // Radius in blocks around you where Softraced traces lighting (capped by the voxel window: 128, or 256 with Wide Voxel Window). Independent of render distance. [16 32 48 64 96 128 192 256]
#define SR_MOD_LIGHTS_PER_CHUNK 20 // Traced lights kept per 16x16 chunk. [5 10 20 40 60 100]
#define SR_MOD_HANDHELD_LIGHTS // Light from torches/lanterns held in your hands (Softraced mod).
//#define SR_MOD_FOLIAGE_TINT // Softraced mod: green tint on grass and leaves in bounced light (fixed plains-like colour, not the real biome colour). Off by default - enable by removing the leading // when editing the file, or via the toggle below.
#define SR_MOD_TEXTURE_COLORS // Softraced mod: per-face colours and roughness/metal data from your resource pack's block textures (LabPBR _s textures).
#define SR_MOD_BLOCK_UPDATE_SPEED 24 // Brick columns the Softraced mod rescans per tick (higher = block changes show sooner, more CPU). [6 12 24 48 96]
#define SR_TEMPORAL 0.92 // Temporal accumulation strength (higher = smoother but slower to react). [0.5 0.7 0.8 0.85 0.9 0.92 0.95 0.97]

//--// Photonics (mod) //-----------------------------------------------------//

#define PHOTONICS_ENABLED // Use the Photonics mod's ray tracing for block lights, soft shadows and global illumination (needs the Photonics mod, otherwise ignored).
#define PHOTONICS_LIGHTING_MODE SIMPLE // [SIMPLE RESTIR]
#define PHOTONICS_ALPHA_MODE BLOCK // [NONE BLOCK VOXEL]
#define PHOTONICS_MAX_LIGHTS 1000 // [250 300 350 500 550 700 750 1000 1500 2000 2500 3000 3500 4000]
#define PHOTONICS_GLINT_STRENGTH 0.2 // [0.0 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0]
#define PHOTONICS_TWO_HANDHELD_RAYS // Trace a separate ray for each hand.
#define PHOTONICS_BLOCKLIGHT_SCALE 4.0 // Scales Photonics' ray-traced block light to match Derivative's exposure. [0.5 1.0 1.5 2.0 3.0 4.0 5.0 6.0 8.0 10.0 15.0 20.0]
#define PHOTONICS_GI_BRIGHTNESS 1.0 // Brightness of Photonics' indirect light (global illumination). [0.0 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.2 1.5 2.0 3.0 4.0 5.0]
#define PHOTONICS_AMBIENT_KEEP 0.25 // How much of Derivative's flat sky ambient stays when Photonics GI is available (Photonics' GI normally replaces it). [0.0 0.1 0.2 0.25 0.3 0.4 0.5 0.6 0.8 1.0]
#define PHOTONICS_REPLACE_GI // Turn off Derivative's shadow-map GI (RSM) while Photonics is active and use Photonics' GI instead.

// Sharp mode
#define PHOTONICS_SHARP_MAX_SAMPLES 20 // [5 10 20 25 30 35 40 45 50 55 60 65 70 75 80 85 90 95 100]

// ReSTIR mode
#define PHOTONICS_RESTIR_INITIAL_SAMPLES 32 // [1 2 4 8 16 32]
#define PHOTONICS_RESTIR_SPR_SAMPLES 5 // [0 1 2 3 4 5 6 7 8 9 10]
#define PHOTONICS_RESTIR_SPR_RADIUS 10 // [5 10 15 20 25 30]
#define PHOTONICS_RESTIR_ACCUMULATION 32 // [1 2 4 8 16 32 48 64]
#define PHOTONICS_RESTIR_DENOISER_PASSES 5 // [0 1 2 3 4 5]
#define PHOTONICS_RESTIR_SOFT_SHADOWS
//#define PHOTONICS_RESTIR_COMBINED_GI // Photonics adds its GI to the direct result (no separate indirect image).

#define DOF_ENABLED
#define DOF_IGNORE_HAND
#define FOCUSING_SPEED 6.0 // [1.0 1.5 2.0 2.5 3.0 3.5 4.0 4.5 5.0 5.5 6.0 6.5 7.0 7.5 8.0 8.5 9.0 9.5 10.0 11.0 12.0 14.0 16.0 20.0 24.0 28.0 30.0]

#define LENS_FLARE_ENABLED
#define LENS_FLARE_STRENGTH 0.5 // [0.0 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0]
#define CHROMATIC_ABERRATION_ENABLED
#define CHROMATIC_ABERRATION_STRENGTH 0.0010 // [0.0000 0.0005 0.0010 0.0015 0.0020 0.0025 0.0030 0.0035 0.0040 0.0045 0.0050 0.0060 0.0070 0.0080 0.0090 0.0100]
#define BLOOM_ENABLED
//#define BLOOM_SUN_ONLY
#define BLUR_SAMPLES 1 // [1 2 3 4 5 6]
#define BLOOM_AMOUNT 1.0 // [0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0 3.0 4.0 5.0 7.0 10.0 15.0 20.0]
#define BLOOMY_FOG

//#define MOTION_BLUR // Motion blur. Makes motion look blurry.
#define MOTION_BLUR_SAMPLES 6 // [3 4 5 6 7 8 10 12 14 16 18 20 24]
#define MOTION_BLUR_STRENGTH 0.5 // [0.0 0.05 0.1 0.15 0.2 0.25 0.3 0.35 0.4 0.45 0.5 0.6 0.7 0.8 0.9 1.0 1.5 2.0 2.5 3.0 3.5 4.0 4.5 5.0 7.0 10.0]

#define TAA_ENABLED // Temporal Anti-Aliasing. Utilizes multiple rendered frames to reconstruct an anti-aliased image similar to supersampling. Can cause some artifacts.
//#define TAA_SHARPEN // Enables catmul rom filter
#define TAA_SHARPNESS 0.7 // [0.05 0.1 0.15 0.2 0.25 0.3 0.35 0.4 0.45 0.5 0.55 0.6 0.65 0.7 0.75 0.8 0.85 0.9 0.95 1.0]

#define AUTO_EXPOSURE
#define AUTO_EXPOSURE_LOD 6 // [1 2 3 4 5 6 7 8 9 10 11 12 14 16]
//#define AUTO_EXPOSURE_VALUE 0.7 // [0.1 0.2 0.3 0.4 0.5 0.6 0.65 0.7 0.75 0.8 0.85 0.9 0.95 1.0 1.5 2.0 3.0 4.0 5.0]
#define EXPOSURE_SPEED 1.0 // [0.1 0.2 0.3 0.5 0.7 1.0 1.3 1.6 2.0 2.5 3.0 5.0 7.0 10.0]
#define AUTO_EXPOSURE_BIAS 0.0 // [-2.0 -1.9 -1.8 -1.7 -1.6 -1.5 -1.4 -1.3 -1.2 -1.1 -1.0 -0.9 -0.8 -0.7 -0.6 -0.5 -0.4 -0.3 -0.2 -0.1 0.0 0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0]
#define MANUAL_EXPOSURE_VALUE 12.0 // [0.1 0.3 0.5 1.0 1.5 2.0 3.0 4.0 5.0 6.0 7.0 8.0 9.0 10.0 12.0 14.0 16.0 18.0 20.0 25.0 30.0 40.0 50.0]

#define CAS_ENABLED // Sharpens the final image (contrast-adaptive sharpening)
#define CAS_STRENGTH 0.3 // [0.0 0.01 0.02 0.03 0.04 0.05 0.06 0.07 0.08 0.09 0.1 0.15 0.2 0.25 0.3 0.35 0.4 0.45 0.5 0.55 0.6 0.65 0.7 0.75 0.8 0.85 0.9 0.95 1.0]

//--// Debug //---------------------------------------------------------------//



#define DEBUG_NORMAL 0 // [0 1 2]

//--// Photonics detection //-------------------------------------------------//

// 'PHOTONICS' is defined by the Photonics mod itself when it is installed.
// Softraced needs no mod-provided define: the pack always declares its buffers and detects the mod at runtime.
#ifdef SOFTRACED_ENABLED
	#define SR_IN_USE
	#if defined SR_GI_ENABLED && defined SR_REPLACE_GI && defined IS_OVERWORLD
		#undef GI_ENABLED
	#endif
#endif

#if defined PHOTONICS && defined PHOTONICS_ENABLED && !defined SR_IN_USE
	#define PHOTONICS_IN_USE

	// Photonics replaces the shadow-map based GI
	#if defined PHOTONICS_REPLACE_GI && defined IS_OVERWORLD
		#undef GI_ENABLED
	#endif
#endif

// Decoy usages so the option parser lists boolean options that are only read
// from shaders.properties or via "#if defined".
#ifdef PHOTONICS_ENABLED
#endif
#ifdef SR_GI_ENABLED
#endif
#ifdef SR_REPLACE_GI
#endif
#ifdef PHOTONICS_TWO_HANDHELD_RAYS
#endif
#ifdef PHOTONICS_RESTIR_SOFT_SHADOWS
#endif
#ifdef PHOTONICS_RESTIR_COMBINED_GI
#endif
#ifdef PHOTONICS_REPLACE_GI
#endif

#endif
