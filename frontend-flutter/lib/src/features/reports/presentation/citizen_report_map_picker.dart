import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:latlong2/latlong.dart' hide Path;

import '../../../core/location/current_location_map_layer.dart';
import '../../../core/location/geocoding_service.dart';
import '../../../core/localization/app_localizations_extension.dart';
import '../data/report_api_service.dart';
import '../domain/report.dart';

class MapPickerResult {
  final LatLng location;
  final String address;

  const MapPickerResult({required this.location, required this.address});
}

class CitizenReportMapPicker extends StatefulWidget {
  const CitizenReportMapPicker({
    super.key,
    required this.reportApiService,
    this.initialLocation,
    this.initialAddress,
    this.geocodingService,
  });

  final ReportApiService reportApiService;
  final LatLng? initialLocation;
  final String? initialAddress;
  final GeocodingService? geocodingService;

  @override
  State<CitizenReportMapPicker> createState() => _CitizenReportMapPickerState();
}

class _CitizenReportMapPickerState extends State<CitizenReportMapPicker>
    with SingleTickerProviderStateMixin {
  late final MapController _mapController;
  late final GeocodingService _geocodingService;
  LatLng? _pinnedLocation;
  LatLng? _currentDeviceLocation;
  String _addressText = '';
  final _reportAddressController = TextEditingController();
  bool _keepEnteredAddress = false;
  String? _unresolvedHouseNumber;
  bool _isGeocoding = false;
  bool _hasChosenLocation = false;
  int _locationRevision = 0;
  int _pinsRevision = 0;

  List<ReportMapPin> _pins = const <ReportMapPin>[];
  double _minLat = 15.95;
  double _minLng = 108.05;
  double _maxLat = 16.18;
  double _maxLng = 108.32;

  final TextEditingController _searchController = TextEditingController();
  final FocusNode _searchFocusNode = FocusNode();
  List<PlaceSearchResult> _addressSuggestions = [];
  bool _isSearchingAddress = false;
  int _searchRevision = 0;
  bool _hasSearchedAddress = false;
  bool _addressSearchFailed = false;
  Timer? _mapIdleTimer;

  // Tính năng bổ sung: radar quét sự cố gần đó (Local Insight Lookup)
  bool _radarActive = false;
  late AnimationController _pulseController;
  int _nearbyDuplicatesCount = 0;

  @override
  void initState() {
    super.initState();
    _mapController = MapController();
    _pinnedLocation = widget.initialLocation ?? const LatLng(16.0544, 108.2022);
    final center = _pinnedLocation!;
    _geocodingService =
        widget.geocodingService ??
        NominatimGeocodingService(
          countryCodes: const ['vn'],
          preferredBounds: PlaceSearchBounds(
            west: (center.longitude - 0.25).clamp(-180.0, 180.0),
            south: (center.latitude - 0.25).clamp(-90.0, 90.0),
            east: (center.longitude + 0.25).clamp(-180.0, 180.0),
            north: (center.latitude + 0.25).clamp(-90.0, 90.0),
          ),
        );
    _hasChosenLocation = widget.initialLocation != null;
    _setAddress(widget.initialAddress ?? '');
    _keepEnteredAddress = PlaceSearchResult.houseNumberIn(_addressText) != null;
    _searchController.text = _addressText;
    _searchFocusNode.addListener(_onSearchFocusChanged);

    _pulseController = AnimationController(
      vsync: this,
      duration: const Duration(seconds: 2),
    );

    // Kích hoạt nạp danh sách pins ban đầu
    _loadNearbyPins();
  }

  @override
  void dispose() {
    _mapIdleTimer?.cancel();
    _searchFocusNode.removeListener(_onSearchFocusChanged);
    _searchController.dispose();
    _reportAddressController.dispose();
    _searchFocusNode.dispose();
    _pulseController.dispose();
    _mapController.dispose();
    super.dispose();
  }

  void _onSearchFocusChanged() {
    if (mounted) setState(() {});
  }

  void _setAddress(String address) {
    _addressText = address;
    _reportAddressController.text = address;
  }

  Future<void> _loadNearbyPins() async {
    final revision = ++_pinsRevision;
    try {
      final pins = await widget.reportApiService.fetchMapPins(
        minLat: _minLat,
        minLng: _minLng,
        maxLat: _maxLat,
        maxLng: _maxLng,
      );
      if (mounted && revision == _pinsRevision) {
        setState(() {
          _pins = pins;
          _checkNearbyDuplicates();
        });
      }
    } catch (_) {}
  }

  void _checkNearbyDuplicates() {
    if (_pinnedLocation == null) return;
    const Distance distance = Distance();
    int count = 0;
    for (final pin in _pins) {
      final double meters = distance.as(
        LengthUnit.Meter,
        _pinnedLocation!,
        LatLng(pin.latitude, pin.longitude),
      );
      if (meters <= 100) {
        count++;
      }
    }
    setState(() {
      _nearbyDuplicatesCount = count;
    });
  }

  void _onSearchQueryChanged(String query) {
    setState(() {
      _searchRevision++;
      _addressSuggestions = [];
      _isSearchingAddress = false;
      _hasSearchedAddress = false;
      _addressSearchFailed = false;
    });
  }

  Future<void> _searchAddresses([String? query]) async {
    final trimmedQuery = (query ?? _searchController.text).trim();
    if (trimmedQuery.isEmpty || _isSearchingAddress) return;
    final revision = ++_searchRevision;

    setState(() {
      _isSearchingAddress = true;
      _hasSearchedAddress = true;
      _addressSearchFailed = false;
      _addressSuggestions = [];
    });

    try {
      final suggestions = await _geocodingService.searchPlaces(
        query: trimmedQuery,
        languageCode: Localizations.localeOf(context).languageCode,
        near: _pinnedLocation == null
            ? null
            : PlaceSearchLocation(
                latitude: _pinnedLocation!.latitude,
                longitude: _pinnedLocation!.longitude,
              ),
      );
      if (!mounted || revision != _searchRevision) return;
      final matches = suggestions
          .map((place) => place.forQuery(trimmedQuery))
          .toList();
      if (matches.length == 1) {
        _selectSearchResult(matches.single);
        return;
      }
      setState(() => _addressSuggestions = matches);
    } catch (_) {
      if (mounted && revision == _searchRevision) {
        setState(() => _addressSearchFailed = true);
      }
    } finally {
      if (mounted && revision == _searchRevision) {
        setState(() => _isSearchingAddress = false);
      }
    }
  }

  void _selectSearchResult(PlaceSearchResult result) {
    _mapIdleTimer?.cancel();
    _searchRevision++;
    _locationRevision++;
    final location = LatLng(result.latitude, result.longitude);
    setState(() {
      _hasChosenLocation = true;
      _pinnedLocation = location;
      _setAddress(result.addressForReport);
      _keepEnteredAddress = result.requestedHouseNumber != null;
      _unresolvedHouseNumber = result.requiresPrecisePin
          ? result.requestedHouseNumber
          : null;
      _searchController.text = _addressText;
      _addressSuggestions = [];
      _hasSearchedAddress = false;
      _isSearchingAddress = false;
      _isGeocoding = false;
    });
    _searchFocusNode.unfocus();
    _mapController.move(location, 18.0);
    _checkNearbyDuplicates();
    unawaited(_loadNearbyPins());
  }

  Future<void> _fetchAddressFromCoordinates(LatLng coordinates) async {
    final revision = ++_locationRevision;
    setState(() {
      _isGeocoding = true;
    });

    try {
      final place = await _geocodingService.reverseGeocode(
        latitude: coordinates.latitude,
        longitude: coordinates.longitude,
        languageCode: Localizations.localeOf(context).languageCode,
      );
      if (!mounted || revision != _locationRevision) return;
      final displayName = place?.displayName ?? _coordinateAddress(coordinates);
      setState(() {
        if (!_keepEnteredAddress) _setAddress(displayName);
      });
    } catch (_) {
      if (mounted && revision == _locationRevision) {
        setState(() {
          if (!_keepEnteredAddress) {
            _setAddress(_coordinateAddress(coordinates));
          }
        });
      }
    } finally {
      if (mounted && revision == _locationRevision) {
        setState(() => _isGeocoding = false);
      }
    }
  }

  String _coordinateAddress(LatLng coordinates) =>
      context.l10n.mapSelectedLocationCoordinates(
        coordinates.latitude.toStringAsFixed(6),
        coordinates.longitude.toStringAsFixed(6),
      );

  void _pinCoordinates(LatLng coordinates) {
    _mapIdleTimer?.cancel();
    _searchRevision++;
    _locationRevision++;
    setState(() {
      _hasChosenLocation = true;
      _pinnedLocation = coordinates;
      if (!_keepEnteredAddress) _setAddress('');
      _addressSuggestions = [];
      _hasSearchedAddress = false;
      _isSearchingAddress = false;
      _isGeocoding = true;
    });
    _searchFocusNode.unfocus();
    _mapController.move(coordinates, _mapController.camera.zoom);
    _handleMapCameraIdle();
  }

  void _handleMapPositionChanged(MapCamera camera, bool hasGesture) {
    final bounds = camera.visibleBounds;
    _minLat = bounds.southWest.latitude;
    _minLng = bounds.southWest.longitude;
    _maxLat = bounds.northEast.latitude;
    _maxLng = bounds.northEast.longitude;

    if (!hasGesture && _hasChosenLocation) return;
    if (hasGesture) {
      _searchRevision++;
      _hasChosenLocation = true;
      _searchFocusNode.unfocus();
    }
    _locationRevision++;
    setState(() {
      _pinnedLocation = camera.center;
      if (!_keepEnteredAddress) _setAddress('');
      _addressSuggestions = [];
      _hasSearchedAddress = false;
      _isSearchingAddress = false;
      _isGeocoding = true;
    });
    _mapIdleTimer?.cancel();
    _mapIdleTimer = Timer(
      const Duration(milliseconds: 600),
      _handleMapCameraIdle,
    );
  }

  void _handleMapCameraIdle() {
    _mapIdleTimer?.cancel();
    if (_pinnedLocation != null) {
      if (mounted) {
        setState(() {});
      }
      _fetchAddressFromCoordinates(_pinnedLocation!);
      _checkNearbyDuplicates();
      unawaited(_loadNearbyPins());
    }
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colorScheme = theme.colorScheme;

    return LayoutBuilder(
      builder: (context, constraints) {
        final isDesktop = constraints.maxWidth >= 900;
        final panelWidth = isDesktop ? 420.0 : constraints.maxWidth;
        final showLocationPanel =
            isDesktop ||
            (!_searchFocusNode.hasFocus && _addressSuggestions.isEmpty);
        final panelHeight =
            ((constraints.maxHeight - MediaQuery.viewInsetsOf(context).bottom) *
                    .52)
                .clamp(180.0, 420.0);
        final mapBottom = !isDesktop && showLocationPanel ? panelHeight : 0.0;

        return Scaffold(
          body: Stack(
            children: [
              Positioned.fill(
                right: isDesktop ? panelWidth : 0,
                bottom: mapBottom,
                child: FlutterMap(
                  mapController: _mapController,
                  options: MapOptions(
                    initialCenter:
                        _pinnedLocation ?? const LatLng(16.0544, 108.2022),
                    initialZoom: 16.0,
                    minZoom: 4.0,
                    maxZoom: 18.0,
                    onPositionChanged: _handleMapPositionChanged,
                    onTap: (_, location) => _pinCoordinates(location),
                  ),
                  children: [
                    TileLayer(
                      urlTemplate:
                          'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
                      userAgentPackageName: 'com.smartcity.report',
                    ),
                    MarkerLayer(
                      markers: _pins.map((pin) {
                        final color = _getCategoryColorLocal(pin.category);
                        return Marker(
                          point: LatLng(pin.latitude, pin.longitude),
                          width: 38,
                          height: 38,
                          child: Container(
                            decoration: BoxDecoration(
                              color: color.withValues(alpha: 0.14),
                              shape: BoxShape.circle,
                              border: Border.all(
                                color: color.withValues(alpha: 0.65),
                              ),
                            ),
                            child: Icon(
                              _getCategoryIconLocal(pin.category),
                              color: color,
                              size: 19,
                            ),
                          ),
                        );
                      }).toList(),
                    ),
                    CurrentLocationMapLayer(
                      mapController: _mapController,
                      centerOnFirstFix: !_hasChosenLocation,
                      onLocationChanged: (location) {
                        if (mounted) {
                          setState(() => _currentDeviceLocation = location);
                        }
                      },
                    ),
                  ],
                ),
              ),

              if (_radarActive)
                Positioned.fill(
                  right: isDesktop ? panelWidth : 0,
                  bottom: mapBottom,
                  child: IgnorePointer(
                    child: Center(
                      child: AnimatedBuilder(
                        animation: _pulseController,
                        builder: (context, child) {
                          final value = _pulseController.value;
                          return Container(
                            width: 120 * value,
                            height: 120 * value,
                            decoration: BoxDecoration(
                              shape: BoxShape.circle,
                              color: colorScheme.primary.withValues(
                                alpha: (1 - value) * 0.12,
                              ),
                              border: Border.all(
                                color: colorScheme.primary.withValues(
                                  alpha: (1 - value) * 0.35,
                                ),
                              ),
                            ),
                          );
                        },
                      ),
                    ),
                  ),
                ),

              Positioned.fill(
                right: isDesktop ? panelWidth : 0,
                bottom: mapBottom,
                child: IgnorePointer(
                  child: Center(
                    child: Transform.translate(
                      offset: const Offset(0, -18),
                      child: Column(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Container(
                            width: 50,
                            height: 50,
                            decoration: BoxDecoration(
                              color: colorScheme.primary,
                              borderRadius: BorderRadius.circular(17),
                              boxShadow: [
                                BoxShadow(
                                  color: colorScheme.shadow.withValues(
                                    alpha: 0.24,
                                  ),
                                  blurRadius: 12,
                                  offset: const Offset(0, 5),
                                ),
                              ],
                            ),
                            child: Icon(
                              Icons.location_on,
                              color: colorScheme.onPrimary,
                              size: 30,
                            ),
                          ),
                          Container(
                            width: 10,
                            height: 10,
                            margin: const EdgeInsets.only(top: 5),
                            decoration: BoxDecoration(
                              color: colorScheme.shadow.withValues(alpha: 0.35),
                              shape: BoxShape.circle,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                ),
              ),

              Positioned(
                top: MediaQuery.of(context).padding.top + 14,
                left: 14,
                right: isDesktop ? panelWidth + 28 : 14,
                child: Align(
                  alignment: Alignment.topCenter,
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(maxWidth: 620),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Material(
                          elevation: 5,
                          shadowColor: colorScheme.shadow.withValues(
                            alpha: 0.16,
                          ),
                          color: colorScheme.surface,
                          borderRadius: BorderRadius.circular(18),
                          child: Row(
                            children: [
                              IconButton(
                                tooltip: context.l10n.commonBack,
                                onPressed: () => Navigator.of(context).pop(),
                                icon: const Icon(Icons.arrow_back),
                              ),
                              Expanded(
                                child: TextField(
                                  controller: _searchController,
                                  focusNode: _searchFocusNode,
                                  onChanged: _onSearchQueryChanged,
                                  textInputAction: TextInputAction.search,
                                  onSubmitted: _searchAddresses,
                                  decoration: InputDecoration(
                                    hintText: context.l10n.mapPickerSearchHint,
                                    border: InputBorder.none,
                                  ),
                                ),
                              ),
                              if (_isSearchingAddress)
                                const Padding(
                                  padding: EdgeInsets.only(right: 14),
                                  child: SizedBox.square(
                                    dimension: 18,
                                    child: CircularProgressIndicator(
                                      strokeWidth: 2,
                                    ),
                                  ),
                                )
                              else if (_searchController.text.isNotEmpty)
                                IconButton(
                                  tooltip: context.l10n.commonClearSearch,
                                  onPressed: () {
                                    _searchController.clear();
                                    _onSearchQueryChanged('');
                                  },
                                  icon: const Icon(Icons.close),
                                ),
                              IconButton(
                                tooltip: context.l10n.mapSearchPlacesTooltip,
                                onPressed:
                                    _isSearchingAddress ||
                                        _searchController.text.trim().isEmpty
                                    ? null
                                    : () => _searchAddresses(),
                                icon: const Icon(Icons.search),
                              ),
                            ],
                          ),
                        ),
                        if (_hasSearchedAddress &&
                            !_isSearchingAddress &&
                            (_addressSearchFailed ||
                                _addressSuggestions.isEmpty))
                          Container(
                            margin: const EdgeInsets.only(top: 8),
                            padding: const EdgeInsets.all(14),
                            decoration: BoxDecoration(
                              color: colorScheme.surface,
                              borderRadius: BorderRadius.circular(16),
                            ),
                            child: Text(
                              _addressSearchFailed
                                  ? context.l10n.mapPickerSearchFailed
                                  : context.l10n.mapPickerNoAddressResults,
                            ),
                          ),
                        if (_addressSuggestions.isNotEmpty)
                          Container(
                            margin: const EdgeInsets.only(top: 8),
                            constraints: BoxConstraints(
                              maxHeight:
                                  (constraints.maxHeight -
                                          MediaQuery.viewInsetsOf(
                                            context,
                                          ).bottom -
                                          110)
                                      .clamp(80.0, 260.0),
                            ),
                            decoration: BoxDecoration(
                              color: colorScheme.surface,
                              borderRadius: BorderRadius.circular(16),
                              border: Border.all(
                                color: colorScheme.outlineVariant,
                              ),
                              boxShadow: [
                                BoxShadow(
                                  color: colorScheme.shadow.withValues(
                                    alpha: 0.12,
                                  ),
                                  blurRadius: 12,
                                  offset: const Offset(0, 4),
                                ),
                              ],
                            ),
                            clipBehavior: Clip.antiAlias,
                            child: ListView.separated(
                              shrinkWrap: true,
                              padding: EdgeInsets.zero,
                              itemCount: _addressSuggestions.length,
                              separatorBuilder: (_, __) => Divider(
                                height: 1,
                                color: colorScheme.outlineVariant,
                              ),
                              itemBuilder: (context, index) {
                                final suggestion = _addressSuggestions[index];
                                final displayName = suggestion.displayName;
                                return Material(
                                  color: Colors.transparent,
                                  child: ListTile(
                                    leading: Icon(
                                      Icons.place_outlined,
                                      color: colorScheme.primary,
                                    ),
                                    title: Text(
                                      displayName,
                                      maxLines: 2,
                                      overflow: TextOverflow.ellipsis,
                                    ),
                                    subtitle: suggestion.requiresPrecisePin
                                        ? Text(
                                            context
                                                .l10n
                                                .mapPickerApproximateResult,
                                          )
                                        : null,
                                    onTap: () =>
                                        _selectSearchResult(suggestion),
                                  ),
                                );
                              },
                            ),
                          ),
                      ],
                    ),
                  ),
                ),
              ),

              Positioned(
                right: isDesktop ? panelWidth + 20 : 14,
                bottom: isDesktop ? 20 : mapBottom + 14,
                child: Column(
                  children: [
                    FloatingActionButton.small(
                      heroTag: 'radar_btn',
                      tooltip: context.l10n.mapCheckNearbyReportsTooltip,
                      backgroundColor: _radarActive
                          ? colorScheme.primaryContainer
                          : colorScheme.surface,
                      foregroundColor: colorScheme.primary,
                      onPressed: () {
                        setState(() {
                          _radarActive = !_radarActive;
                          if (_radarActive) {
                            _pulseController.repeat();
                            _checkNearbyDuplicates();
                          } else {
                            _pulseController.stop();
                          }
                        });
                      },
                      child: const Icon(Icons.radar),
                    ),
                    const SizedBox(height: 10),
                    FloatingActionButton.small(
                      heroTag: 'my_location_btn',
                      tooltip: context.l10n.mapUseCurrentLocationTooltip,
                      backgroundColor: colorScheme.surface,
                      foregroundColor: colorScheme.primary,
                      onPressed: _currentDeviceLocation == null
                          ? null
                          : () {
                              final currentLocation = _currentDeviceLocation!;
                              _pinCoordinates(currentLocation);
                            },
                      child: Icon(
                        _currentDeviceLocation == null
                            ? Icons.location_searching
                            : Icons.my_location,
                      ),
                    ),
                  ],
                ),
              ),

              if (showLocationPanel)
                Positioned(
                  right: 0,
                  bottom: 0,
                  top: isDesktop ? 0 : null,
                  left: isDesktop ? null : 0,
                  width: isDesktop ? panelWidth : null,
                  height: isDesktop ? null : panelHeight,
                  child: Align(
                    alignment: isDesktop
                        ? Alignment.centerRight
                        : Alignment.bottomCenter,
                    child: Container(
                      margin: isDesktop
                          ? const EdgeInsets.all(16)
                          : EdgeInsets.zero,
                      padding: EdgeInsets.fromLTRB(
                        22,
                        20,
                        22,
                        isDesktop ? 22 : 28,
                      ),
                      decoration: BoxDecoration(
                        color: colorScheme.surface,
                        borderRadius: isDesktop
                            ? BorderRadius.circular(24)
                            : const BorderRadius.vertical(
                                top: Radius.circular(24),
                              ),
                        boxShadow: [
                          BoxShadow(
                            color: colorScheme.shadow.withValues(alpha: 0.14),
                            blurRadius: 24,
                            offset: const Offset(0, -6),
                          ),
                        ],
                      ),
                      child: SafeArea(
                        top: false,
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Expanded(
                              child: SingleChildScrollView(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(
                                      context.l10n.mapConfirmLocationTooltip,
                                      style: theme.textTheme.headlineSmall
                                          ?.copyWith(
                                            fontWeight: FontWeight.w800,
                                          ),
                                    ),
                                    const SizedBox(height: 6),
                                    Text(
                                      context.l10n.mapMovePinInstruction,
                                      style: theme.textTheme.bodyMedium
                                          ?.copyWith(
                                            color: colorScheme.onSurfaceVariant,
                                          ),
                                    ),
                                    const SizedBox(height: 18),
                                    TextField(
                                      key: const ValueKey(
                                        'map-picker-report-address',
                                      ),
                                      controller: _reportAddressController,
                                      minLines: 2,
                                      maxLines: 3,
                                      maxLength: 255,
                                      decoration: InputDecoration(
                                        labelText: context
                                            .l10n
                                            .mapPickerReportAddressLabel,
                                        prefixIcon: const Icon(
                                          Icons.location_on_outlined,
                                        ),
                                        border: const OutlineInputBorder(),
                                        counterText: '',
                                      ),
                                      onChanged: (value) => setState(() {
                                        _addressText = value;
                                        _keepEnteredAddress = true;
                                        _unresolvedHouseNumber =
                                            PlaceSearchResult.houseNumberIn(
                                              value,
                                            );
                                      }),
                                    ),
                                    const SizedBox(height: 8),
                                    if (_unresolvedHouseNumber == null)
                                      Text(
                                        _isGeocoding
                                            ? context.l10n.mapLoadingAddress
                                            : context
                                                  .l10n
                                                  .mapPickerAddressAccuracyHint,
                                        style: theme.textTheme.bodySmall
                                            ?.copyWith(
                                              color:
                                                  colorScheme.onSurfaceVariant,
                                            ),
                                      ),
                                    const SizedBox(height: 14),
                                    Container(
                                      padding: const EdgeInsets.all(14),
                                      decoration: BoxDecoration(
                                        color: _nearbyDuplicatesCount > 0
                                            ? colorScheme.errorContainer
                                            : colorScheme.primaryContainer
                                                  .withValues(alpha: 0.55),
                                        borderRadius: BorderRadius.circular(16),
                                      ),
                                      child: Row(
                                        crossAxisAlignment:
                                            CrossAxisAlignment.start,
                                        children: [
                                          Icon(
                                            _nearbyDuplicatesCount > 0
                                                ? Icons.warning_amber_rounded
                                                : Icons.check_circle_outline,
                                            color: _nearbyDuplicatesCount > 0
                                                ? colorScheme.onErrorContainer
                                                : colorScheme
                                                      .onPrimaryContainer,
                                          ),
                                          const SizedBox(width: 10),
                                          Expanded(
                                            child: Text(
                                              context.l10n.mapNearbyReportCount(
                                                _nearbyDuplicatesCount,
                                                100,
                                              ),
                                              style: theme.textTheme.bodySmall
                                                  ?.copyWith(
                                                    color:
                                                        _nearbyDuplicatesCount >
                                                            0
                                                        ? colorScheme
                                                              .onErrorContainer
                                                        : colorScheme
                                                              .onPrimaryContainer,
                                                    fontWeight: FontWeight.w600,
                                                  ),
                                            ),
                                          ),
                                        ],
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                            ),
                            const SizedBox(height: 12),
                            Row(
                              children: [
                                Expanded(
                                  child: OutlinedButton(
                                    onPressed: () =>
                                        Navigator.of(context).pop(),
                                    child: Text(context.l10n.commonCancel),
                                  ),
                                ),
                                const SizedBox(width: 10),
                                Expanded(
                                  child: FilledButton.icon(
                                    onPressed:
                                        _isGeocoding || _pinnedLocation == null
                                        ? null
                                        : () {
                                            Navigator.of(context).pop(
                                              MapPickerResult(
                                                location: _pinnedLocation!,
                                                address: _addressText,
                                              ),
                                            );
                                          },
                                    icon: const Icon(Icons.check),
                                    label: Text(
                                      context.l10n.mapConfirmPinnedLocation,
                                    ),
                                  ),
                                ),
                              ],
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                ),
            ],
          ),
        );
      },
    );
  }

  IconData _getCategoryIconLocal(ReportCategory category) {
    switch (category) {
      case ReportCategory.roadDamage:
        return Icons.construction;
      case ReportCategory.streetLight:
        return Icons.lightbulb;
      case ReportCategory.garbage:
        return Icons.delete_outline;
      case ReportCategory.waterLeak:
        return Icons.opacity;
      case ReportCategory.drainage:
        return Icons.waves;
      case ReportCategory.trafficSign:
        return Icons.traffic;
      case ReportCategory.treeBlockage:
        return Icons.park;
      case ReportCategory.other:
        return Icons.help_outline;
    }
  }

  Color _getCategoryColorLocal(ReportCategory category) {
    switch (category) {
      case ReportCategory.roadDamage:
        return Colors.deepOrange;
      case ReportCategory.streetLight:
        return Colors.amber.shade700;
      case ReportCategory.garbage:
        return Colors.brown;
      case ReportCategory.waterLeak:
        return Colors.blue;
      case ReportCategory.drainage:
        return Colors.teal;
      case ReportCategory.trafficSign:
        return Colors.red.shade600;
      case ReportCategory.treeBlockage:
        return Colors.green.shade700;
      case ReportCategory.other:
        return Colors.blueGrey;
    }
  }
}
